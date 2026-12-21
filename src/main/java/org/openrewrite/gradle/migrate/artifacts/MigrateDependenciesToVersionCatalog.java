/*
 * Copyright 2025 the original author or authors.
 * <p>
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 * <p>
 * https://www.apache.org/licenses/LICENSE-2.0
 * <p>
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.openrewrite.gradle.migrate.artifacts;

import lombok.EqualsAndHashCode;
import lombok.Value;
import org.jspecify.annotations.Nullable;
import org.openrewrite.*;
import org.openrewrite.gradle.IsBuildGradle;
import org.openrewrite.gradle.trait.GradleDependency;
import org.openrewrite.gradle.trait.VersionCatalog;
import org.openrewrite.gradle.trait.VersionCatalogLibrary;
import org.openrewrite.groovy.GroovyIsoVisitor;
import org.openrewrite.groovy.tree.G;
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JLeftPadded;
import org.openrewrite.java.tree.Space;
import org.openrewrite.kotlin.tree.K;
import org.openrewrite.marker.Markers;
import org.openrewrite.marker.SearchResult;
import org.openrewrite.maven.tree.GroupArtifact;
import org.openrewrite.maven.tree.Version;
import org.openrewrite.properties.PropertiesVisitor;
import org.openrewrite.properties.tree.Properties;
import org.openrewrite.toml.TomlParser;
import org.openrewrite.toml.tree.Toml;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static java.util.Collections.emptyList;
import static java.util.Collections.emptyMap;
import static java.util.Collections.singletonList;
import static org.openrewrite.internal.ListUtils.mapFirst;

@Value
@EqualsAndHashCode(callSuper = false)
public class MigrateDependenciesToVersionCatalog extends ScanningRecipe<MigrateDependenciesToVersionCatalog.DependencyAccumulator> {

    private static final String CATALOG_PATH = "gradle/libs.versions.toml";
    private static final String GRADLE_PROPERTIES = "gradle.properties";

    String displayName = "Migrate Gradle project dependencies to version catalog";

    String description = "Migrates Gradle project dependencies to use the [version catalog](https://docs.gradle.org/current/userguide/platforms.html) feature. " +
                "Supports migrating dependency declarations of various forms:\n" +
                " * `String` notation: `\"group:artifact:version\"`\n" +
                " * `Map` notation: `group: 'group', name: 'artifact', version: 'version'`\n" +
                " * Property references: `\"group:artifact:$version\"` or `\"group:artifact:${version}\"`\n\n" +
                "The recipe will:\n" +
                " * Create a `gradle/libs.versions.toml` file with version declarations\n" +
                " * Replace dependency declarations with catalog references (e.g., `libs.spring.core`)\n" +
                " * Migrate version properties from `gradle.properties` to the version catalog\n" +
                " * Preserve project dependencies unchanged\n\n" +
                "**Note:** If a version catalog already exists, the recipe will not modify it.";

    static class DependencyAccumulator {
        final List<Declaration> declarations = new ArrayList<>();
        final Map<String, String> propertyValues = new LinkedHashMap<>();
        final List<String> scriptTexts = new ArrayList<>();
        final List<Path> settingsDirectories = new ArrayList<>();
        final Map<Path, Map<String, CatalogEntry>> librariesByCatalogDirectory = new HashMap<>();
        final Map<String, Boolean> assignedVariables = new HashMap<>();

        @Nullable
        Map<String, CatalogEntry> catalog;

        /**
         * Catalog entries keyed by {@code group:artifact}, preferring libraries of an existing catalog and otherwise holding the highest declared version under a unique alias.
         */
        Map<String, CatalogEntry> getCatalog() {
            if (catalog != null) {
                return catalog;
            }

            Map<String, Declaration> highestDeclarations = new LinkedHashMap<>();
            for (Declaration declaration : declarations) {
                if (isMigratable(declaration)) {
                    highestDeclarations.merge(declaration.getGroupArtifact(), declaration, (a, b) ->
                            new Version(resolveVersion(b.version)).compareTo(new Version(resolveVersion(a.version))) > 0 ? b : a);
                }
            }

            Map<String, Integer> artifactAliasCounts = new HashMap<>();
            for (Declaration declaration : highestDeclarations.values()) {
                artifactAliasCounts.merge(toAlias(declaration.artifact), 1, Integer::sum);
            }

            boolean catalogExists = catalogExists();
            Map<String, CatalogEntry> existingLibraries = librariesByCatalogDirectory.getOrDefault(rootDirectory(), emptyMap());
            Set<String> existingAliases = new HashSet<>();
            for (CatalogEntry existing : existingLibraries.values()) {
                existingAliases.add(existing.alias);
            }
            Set<String> usedAliases = new HashSet<>(existingAliases);
            for (Declaration declaration : highestDeclarations.values()) {
                String artifactAlias = toAlias(declaration.artifact);
                if (artifactAliasCounts.get(artifactAlias) == 1) {
                    usedAliases.add(artifactAlias);
                }
            }

            catalog = new LinkedHashMap<>();
            for (Declaration declaration : highestDeclarations.values()) {
                String group = declaration.group;
                String artifact = declaration.artifact;
                String artifactAlias = toAlias(artifact);
                CatalogEntry existing = existingLibraries.get(declaration.getGroupArtifact());
                if (existing != null) {
                    catalog.put(declaration.getGroupArtifact(), existing);
                    continue;
                }
                if (catalogExists) {
                    continue;
                }
                String alias = artifactAliasCounts.get(artifactAlias) == 1 && !existingAliases.contains(artifactAlias) ?
                        artifactAlias :
                        uniqueAlias(usedAliases, qualifiedAlias(group, artifact, true), qualifiedAlias(group, artifact, false));
                catalog.put(declaration.getGroupArtifact(), new CatalogEntry(group, artifact, resolveVersion(declaration.version), alias));
            }
            return catalog;
        }

        /**
         * Catalog entry the declaration is replaced with, or {@code null} if it stays as written.
         */
        @Nullable
        CatalogEntry migrationTarget(Declaration declaration) {
            if (!isMigratable(declaration)) {
                return null;
            }
            CatalogEntry entry = getCatalog().get(declaration.getGroupArtifact());
            return entry != null && entry.version.equals(resolveVersion(declaration.version)) ? entry : null;
        }

        /**
         * Whether a declaration can reference the catalog, which requires a known version in a script that sees the root build's catalog.
         */
        private boolean isMigratable(Declaration declaration) {
            return declaration.eligible &&
                   (declaration.versionVariable == null ||
                    propertyValues.containsKey(declaration.versionVariable) && !isAssignedInScripts(declaration.versionVariable)) &&
                   isProjectBuildScript(declaration.sourcePath);
        }

        /**
         * Whether a script assigns the variable, which then shadows the {@code gradle.properties} value of the same name.
         */
        private boolean isAssignedInScripts(String name) {
            return assignedVariables.computeIfAbsent(name, n -> {
                String quoted = Pattern.quote(n);
                Pattern assignment = Pattern.compile(
                        "(?<![\\w\"'])" + quoted + "\\s*(:\\s*[\\w.?<>]+\\s*)?=(?!=)" +
                        "|\\[\\s*[\"']" + quoted + "[\"']\\s*]\\s*=(?!=)" +
                        "|\\bset\\(\\s*[\"']" + quoted + "[\"']");
                for (String text : scriptTexts) {
                    if (assignment.matcher(text).find()) {
                        return true;
                    }
                }
                return false;
            });
        }

        private boolean isProjectBuildScript(Path sourcePath) {
            String fileName = sourcePath.getFileName().toString();
            if (!"build.gradle".equals(fileName) && !"build.gradle.kts".equals(fileName)) {
                return false;
            }
            for (Path segment : sourcePath) {
                if ("buildSrc".equals(segment.toString())) {
                    return false;
                }
            }
            Path rootDirectory = rootDirectory();
            for (Path settingsDirectory : settingsDirectories) {
                if (!settingsDirectory.equals(rootDirectory) && sourcePath.startsWith(settingsDirectory)) {
                    return false;
                }
            }
            return true;
        }

        /**
         * Whether the root build already has a version catalog, ignoring those of included builds.
         */
        boolean catalogExists() {
            return librariesByCatalogDirectory.containsKey(rootDirectory());
        }

        private Path rootDirectory() {
            Path rootDirectory = Paths.get("");
            boolean found = false;
            for (Path settingsDirectory : settingsDirectories) {
                if (!found || depth(settingsDirectory) < depth(rootDirectory)) {
                    rootDirectory = settingsDirectory;
                    found = true;
                }
            }
            return rootDirectory;
        }

        private static int depth(Path directory) {
            return directory.toString().isEmpty() ? 0 : directory.getNameCount();
        }

        /**
         * Whether a property can be removed because every script reference to it is a migrated declaration or its {@code by project} delegate.
         */
        boolean canRemoveProperty(String name) {
            if (!propertyValues.containsKey(name)) {
                return false;
            }
            int migratedReferences = 0;
            for (Declaration declaration : declarations) {
                if (name.equals(declaration.versionVariable) && migrationTarget(declaration) != null) {
                    migratedReferences += declaration.variableReferences;
                }
            }
            if (migratedReferences == 0) {
                return false;
            }
            Pattern reference = Pattern.compile("(?<!\\w)" + Pattern.quote(name) + "(?!\\w)");
            Pattern delegate = Pattern.compile("\\bval\\s+" + Pattern.quote(name) + "\\s*(:\\s*[\\w.?]+\\s*)?by\\s+project(?![\\w.])");
            int references = 0;
            int delegates = 0;
            for (String text : scriptTexts) {
                references += count(reference, text);
                delegates += count(delegate, text);
            }
            return references == migratedReferences + delegates;
        }

        String resolveVersion(String version) {
            return propertyValues.getOrDefault(version, version);
        }
    }

    @Value
    static class Declaration {
        String group;
        String artifact;
        String version;

        @Nullable
        String versionVariable;

        /**
         * Number of times the declaration mentions its version variable.
         */
        int variableReferences;

        /**
         * Whether the notation holds nothing but coordinates in a block where the {@code libs} accessor resolves.
         */
        boolean eligible;

        Path sourcePath;

        String getGroupArtifact() {
            return group + ":" + artifact;
        }

        static @Nullable Declaration of(GradleDependency dependency, Path sourcePath) {
            String group = dependency.getDeclaredGroupId();
            String artifact = dependency.getDeclaredArtifactId();
            String version = dependency.getDeclaredVersion();
            if (group == null || artifact == null || version == null) {
                return null;
            }
            J.MethodInvocation m = dependency.getTree();
            String versionVariable = dependency.getVersionVariable();
            boolean knownVersion = true;
            if (versionVariable == null) {
                Expression versionValue = mapVersionValue(m);
                if (versionValue instanceof J.Identifier) {
                    versionVariable = ((J.Identifier) versionValue).getSimpleName();
                } else if (versionValue != null && !(versionValue instanceof J.Literal)) {
                    knownVersion = false;
                }
            }
            int variableReferences = 0;
            if (versionVariable != null) {
                Pattern reference = Pattern.compile("(?<!\\w)" + Pattern.quote(versionVariable) + "(?!\\w)");
                for (Expression arg : m.getArguments()) {
                    if (!(arg instanceof J.Lambda)) {
                        variableReferences += count(reference, arg.printTrimmed(dependency.getCursor()));
                    }
                }
            }
            boolean eligible = knownVersion && hasOnlyCoordinates(m) && isCatalogAccessible(dependency.getCursor(), sourcePath);
            return new Declaration(group, artifact, version, versionVariable, variableReferences, eligible, sourcePath);
        }
    }

    @Value
    static class CatalogEntry {
        String group;
        String artifact;
        String version;
        String alias;
    }

    private static int count(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        int count = 0;
        while (matcher.find()) {
            count++;
        }
        return count;
    }

    /**
     * Hyphenated catalog alias whose segments start with a letter, so that Gradle generates a property accessor for each segment.
     */
    static String toAlias(String name) {
        return name.toLowerCase()
                .replaceAll("[^a-z0-9-]", "-")
                .replaceAll("-+", "-")
                .replaceAll("^-|-$", "")
                .replaceAll("-(?=[0-9])", "");
    }

    /**
     * Alias prefixed with the group, such as {@code dropwizard-metrics5-core} for {@code io.dropwizard.metrics5:metrics-core}.
     */
    static String qualifiedAlias(String group, String artifact, boolean omitTopLevelDomain) {
        List<String> groupSegments = new ArrayList<>(Arrays.asList(toAlias(group).split("-")));
        if (omitTopLevelDomain && groupSegments.size() > 1) {
            groupSegments.remove(0);
        }
        List<String> artifactSegments = new ArrayList<>(Arrays.asList(toAlias(artifact).split("-")));
        if (artifactSegments.size() > 1 && groupSegments.get(groupSegments.size() - 1).startsWith(artifactSegments.get(0))) {
            artifactSegments.remove(0);
        }
        return toAlias(String.join("-", groupSegments) + "-" + String.join("-", artifactSegments));
    }

    /**
     * Claims the first unused candidate, falling back to a numbered variant of the last candidate.
     */
    static String uniqueAlias(Set<String> usedAliases, String... candidates) {
        for (String candidate : candidates) {
            if (usedAliases.add(candidate)) {
                return candidate;
            }
        }
        String last = candidates[candidates.length - 1];
        for (int i = 2; ; i++) {
            String candidate = last + "-v" + i;
            if (usedAliases.add(candidate)) {
                return candidate;
            }
        }
    }

    /**
     * Whether {@code libs} resolves at the cursor, which it does not in {@code buildscript} or, for Kotlin scripts, in blocks configuring other projects.
     */
    private static boolean isCatalogAccessible(Cursor cursor, Path sourcePath) {
        boolean kotlin = sourcePath.toString().endsWith(".kts");
        for (Cursor c = cursor.getParent(); c != null; c = c.getParent()) {
            if (c.getValue() instanceof J.MethodInvocation) {
                String name = ((J.MethodInvocation) c.getValue()).getSimpleName();
                if ("buildscript".equals(name) ||
                    kotlin && ("subprojects".equals(name) || "allprojects".equals(name) || "configure".equals(name))) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Finds the catalog entry that replaces the dependency declared by the method invocation at the cursor.
     */
    private static @Nullable CatalogEntry findCatalogEntry(Cursor cursor, DependencyAccumulator acc) {
        Path sourcePath = cursor.firstEnclosingOrThrow(SourceFile.class).getSourcePath();
        return new GradleDependency.Matcher().get(cursor)
                .map(dep -> Declaration.of(dep, sourcePath))
                .map(acc::migrationTarget)
                .orElse(null);
    }

    private static void collectExistingLibraries(SourceFile catalogFile, DependencyAccumulator acc) {
        Path catalogDirectory = catalogFile.getSourcePath().getParent().getParent();
        Map<String, CatalogEntry> libraries = acc.librariesByCatalogDirectory.computeIfAbsent(
                catalogDirectory == null ? Paths.get("") : catalogDirectory, d -> new LinkedHashMap<>());
        new VersionCatalog.Matcher().get(new Cursor(new Cursor(null, Cursor.ROOT_VALUE), catalogFile)).ifPresent(catalog -> {
            Map<String, String> declarations = catalog.getVersionDeclarations();
            for (VersionCatalog.Entry library : catalog.getLibraryVersions().values()) {
                String version = library.getResolvedVersion(declarations);
                if (version != null && library instanceof VersionCatalogLibrary) {
                    VersionCatalogLibrary catalogLibrary = (VersionCatalogLibrary) library;
                    Toml.KeyValue keyValue = catalogLibrary.getTree();
                    if (keyValue.getKey() instanceof Toml.Identifier) {
                        // Gradle treats '-', '_' and '.' in an alias as accessor separators
                        String alias = ((Toml.Identifier) keyValue.getKey()).getName().replaceAll("[_.]", "-");
                        GroupArtifact ga = catalogLibrary.getGroupArtifact();
                        libraries.put(ga.getGroupId() + ":" + ga.getArtifactId(),
                                new CatalogEntry(ga.getGroupId(), ga.getArtifactId(), version, alias));
                    }
                }
            }
        });
    }

    /**
     * Whether the dependency notation declares only group, artifact and version, so a catalog reference can replace it.
     */
    private static boolean hasOnlyCoordinates(J.MethodInvocation m) {
        if (m.getArguments().isEmpty()) {
            return false;
        }
        Expression notation = m.getArguments().get(0);
        if (notation instanceof G.MapEntry || notation instanceof J.Assignment) {
            for (Expression arg : m.getArguments()) {
                if (arg instanceof G.MapEntry && !isCoordinateKey(((G.MapEntry) arg).getKey()) ||
                    arg instanceof J.Assignment && !isCoordinateKey(((J.Assignment) arg).getVariable())) {
                    return false;
                }
            }
            return true;
        } else if (notation instanceof G.MapLiteral) {
            for (G.MapEntry entry : ((G.MapLiteral) notation).getElements()) {
                if (!isCoordinateKey(entry.getKey())) {
                    return false;
                }
            }
            return true;
        } else if (notation instanceof J.Literal) {
            Object value = ((J.Literal) notation).getValue();
            return value instanceof String && ((String) value).split(":", -1).length == 3 && !((String) value).contains("@");
        }
        List<J> strings = notation instanceof G.GString ? ((G.GString) notation).getStrings() :
                notation instanceof K.StringTemplate ? ((K.StringTemplate) notation).getStrings() :
                        emptyList();
        // A template ending in its version expression has no classifier or extension after the version
        return strings.size() == 2 && strings.get(0) instanceof J.Literal && !(strings.get(1) instanceof J.Literal);
    }

    private static @Nullable Expression mapVersionValue(J.MethodInvocation m) {
        List<Expression> entries = new ArrayList<>(m.getArguments());
        if (!entries.isEmpty() && entries.get(0) instanceof G.MapLiteral) {
            entries = new ArrayList<>(((G.MapLiteral) entries.get(0)).getElements());
        }
        for (Expression entry : entries) {
            if (entry instanceof G.MapEntry && "version".equals(keyName(((G.MapEntry) entry).getKey()))) {
                return ((G.MapEntry) entry).getValue();
            } else if (entry instanceof J.Assignment && "version".equals(keyName(((J.Assignment) entry).getVariable()))) {
                return ((J.Assignment) entry).getAssignment();
            }
        }
        return null;
    }

    private static boolean isCoordinateKey(Expression key) {
        String name = keyName(key);
        return "group".equals(name) || "name".equals(name) || "version".equals(name);
    }

    private static @Nullable String keyName(Expression key) {
        return key instanceof J.Literal ? String.valueOf(((J.Literal) key).getValue()) :
                key instanceof J.Identifier ? ((J.Identifier) key).getSimpleName() :
                        null;
    }

    /**
     * Builds the nested field access, such as {@code libs.junit.jupiter.api}, that references a catalog library.
     */
    private static J.FieldAccess catalogReference(Space prefix, Markers markers, CatalogEntry entry) {
        Expression reference = new J.Identifier(Tree.randomId(), Space.EMPTY, Markers.EMPTY, emptyList(), "libs", null, null);
        String[] segments = entry.alias.split("-");
        for (int i = 0; i < segments.length; i++) {
            boolean outermost = i == segments.length - 1;
            reference = new J.FieldAccess(
                    Tree.randomId(),
                    outermost ? prefix : Space.EMPTY,
                    outermost ? markers : Markers.EMPTY,
                    reference,
                    new JLeftPadded<>(
                            Space.EMPTY,
                            new J.Identifier(Tree.randomId(), Space.EMPTY, Markers.EMPTY, emptyList(), segments[i], null, null),
                            Markers.EMPTY
                    ),
                    null
            );
        }
        return (J.FieldAccess) reference;
    }

    private static boolean isGradleScript(Path path) {
        String fileName = path.toString();
        return fileName.endsWith(".gradle") || fileName.endsWith(".gradle.kts");
    }

    @Override
    public DependencyAccumulator getInitialValue(ExecutionContext ctx) {
        return new DependencyAccumulator();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(DependencyAccumulator acc) {
        return Preconditions.check(
            Preconditions.or(
                new IsBuildGradle<>(),
                new TreeVisitor<Tree, ExecutionContext>() {
                    @Override
                    public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                        if (tree instanceof SourceFile) {
                            Path path = ((SourceFile) tree).getSourcePath();
                            if (path.endsWith(GRADLE_PROPERTIES) || path.endsWith(CATALOG_PATH) || isGradleScript(path)) {
                                return SearchResult.found(tree);
                            }
                        }
                        return tree;
                    }
                }
            ),
            new TreeVisitor<Tree, ExecutionContext>() {
                @Override
                public Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                    if (!(tree instanceof SourceFile)) {
                        return tree;
                    }

                    SourceFile sourceFile = (SourceFile) tree;
                    Path sourcePath = sourceFile.getSourcePath();

                    if (sourcePath.endsWith(CATALOG_PATH)) {
                        collectExistingLibraries(sourceFile, acc);
                        return tree;
                    }

                    if (sourcePath.endsWith(GRADLE_PROPERTIES) && sourceFile instanceof Properties.File) {
                        for (Properties.Content content : ((Properties.File) sourceFile).getContent()) {
                            if (content instanceof Properties.Entry) {
                                Properties.Entry entry = (Properties.Entry) content;
                                acc.propertyValues.put(entry.getKey(), entry.getValue().getText());
                            }
                        }
                        return tree;
                    }

                    if (!isGradleScript(sourcePath)) {
                        return tree;
                    }

                    acc.scriptTexts.add(sourceFile.printAll());
                    String fileName = sourcePath.getFileName().toString();
                    if (fileName.equals("settings.gradle") || fileName.equals("settings.gradle.kts")) {
                        Path directory = sourcePath.getParent();
                        acc.settingsDirectories.add(directory == null ? Paths.get("") : directory);
                        return tree;
                    }

                    return new GradleDependency.Matcher().asVisitor((dep, ctx2) -> {
                        Declaration declaration = Declaration.of(dep, sourcePath);
                        if (declaration != null) {
                            acc.declarations.add(declaration);
                        }
                        return dep.getTree();
                    }).visitNonNull(sourceFile, ctx);
                }
            });
    }

    @Override
    public Collection<? extends SourceFile> generate(DependencyAccumulator acc, ExecutionContext ctx) {
        if (acc.getCatalog().isEmpty() || acc.catalogExists()) {
            return emptyList();
        }

        String tomlContent = generateVersionCatalogContent(acc);

        TomlParser parser = TomlParser.builder().build();
        Toml.Document versionCatalog = parser.parse(ctx, tomlContent)
                .findFirst()
                .map(Toml.Document.class::cast)
                .map(doc -> doc.withSourcePath(Paths.get(CATALOG_PATH)))
                .orElseThrow(() -> new IllegalStateException("Failed to create version catalog file"));

        return singletonList(versionCatalog);
    }

    private String generateVersionCatalogContent(DependencyAccumulator acc) {
        StringBuilder sb = new StringBuilder();

        sb.append("[versions]\n");
        for (CatalogEntry entry : acc.getCatalog().values()) {
            sb.append(entry.alias).append(" = \"").append(entry.version).append("\"\n");
        }

        sb.append("\n[libraries]\n");
        for (CatalogEntry entry : acc.getCatalog().values()) {
            sb.append(entry.alias).append(" = { ");
            sb.append("group = \"").append(entry.group).append("\", ");
            sb.append("name = \"").append(entry.artifact).append("\", ");
            sb.append("version.ref = \"").append(entry.alias).append("\"");
            sb.append(" }\n");
        }

        return sb.toString();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(DependencyAccumulator acc) {
        if (acc.getCatalog().isEmpty()) {
            return TreeVisitor.noop();
        }

        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (tree instanceof SourceFile) {
                    SourceFile sourceFile = (SourceFile) tree;
                    if (sourceFile.getSourcePath().toString().endsWith(GRADLE_PROPERTIES) && sourceFile instanceof Properties.File) {
                        return new PropertiesFileVisitor(acc).visitNonNull(sourceFile, ctx);
                    } else if (sourceFile.getSourcePath().toString().endsWith(".gradle")) {
                        return new GradleFileVisitor(acc).visitNonNull(sourceFile, ctx);
                    } else if (sourceFile.getSourcePath().toString().endsWith(".gradle.kts")) {
                        return new KotlinGradleFileVisitor(acc).visitNonNull(sourceFile, ctx);
                    }
                }
                return tree;
            }
        };
    }

    private static class GradleFileVisitor extends GroovyIsoVisitor<ExecutionContext> {
        private final DependencyAccumulator acc;

        GradleFileVisitor(DependencyAccumulator acc) {
            this.acc = acc;
        }

        @Override
        public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
            J.MethodInvocation m = super.visitMethodInvocation(method, ctx);

            CatalogEntry entry = findCatalogEntry(getCursor(), acc);
            if (entry == null) {
                return m;
            }

            Expression notation = m.getArguments().get(0);
            if (notation instanceof G.MapEntry) {
                // Replace all map entries with a single catalog reference that keeps the first entry's formatting
                return m.withArguments(singletonList(catalogReference(notation.getPrefix(), notation.getMarkers(), entry)));
            }

            return m.withArguments(mapFirst(m.getArguments(), arg ->
                    (arg instanceof J.Literal && ((J.Literal) arg).getValue() instanceof String) || arg instanceof G.GString || arg instanceof G.MapLiteral ?
                            catalogReference(arg.getPrefix(), arg.getMarkers(), entry) :
                            arg));
        }
    }

    private static class KotlinGradleFileVisitor extends JavaIsoVisitor<ExecutionContext> {
        private final DependencyAccumulator acc;
        private boolean removedPropertyDelegations = false;

        KotlinGradleFileVisitor(DependencyAccumulator acc) {
            this.acc = acc;
        }

        @Override
        public  J.@Nullable VariableDeclarations visitVariableDeclarations(J.VariableDeclarations multiVariable, ExecutionContext ctx) {
            J.VariableDeclarations vd = super.visitVariableDeclarations(multiVariable, ctx);

            // Remove a property delegation (val propertyName: String by project) whose property the recipe removes
            for (J.VariableDeclarations.NamedVariable variable : vd.getVariables()) {
                if (acc.canRemoveProperty(variable.getSimpleName()) &&
                    variable.getInitializer() instanceof J.Identifier &&
                    "project".equals(((J.Identifier) variable.getInitializer()).getSimpleName())) {
                    removedPropertyDelegations = true;
                    return null;
                }
            }

            return vd;
        }

        @Override
        public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
            J.MethodInvocation m = super.visitMethodInvocation(method, ctx);

            // Clean up excessive whitespace if property delegations were removed above this statement
            // When property delegations are removed, they leave behind their trailing newlines
            if (removedPropertyDelegations) {
                Space prefix = m.getPrefix();
                String whitespace = prefix.getWhitespace();

                // Count leading newlines
                int newlineCount = 0;
                int lastNewlineIndex = -1;
                for (int i = 0; i < whitespace.length(); i++) {
                    if (whitespace.charAt(i) == '\n') {
                        newlineCount++;
                        lastNewlineIndex = i;
                    } else if (whitespace.charAt(i) != '\r') {
                        break;
                    }
                }

                // If we have 2+ newlines, reduce to 1 newline (no blank lines)
                // This ensures consistent formatting after removing property delegations
                if (newlineCount >= 2) {
                    String remainingWhitespace = lastNewlineIndex + 1 < whitespace.length() ? whitespace.substring(lastNewlineIndex + 1) : "";
                    String normalized = "\n" + remainingWhitespace;
                    m = m.withPrefix(prefix.withWhitespace(normalized));
                    // Reset the flag after cleanup
                    removedPropertyDelegations = false;
                }
            }

            CatalogEntry entry = findCatalogEntry(getCursor(), acc);
            if (entry == null) {
                return m;
            }

            if (m.getArguments().get(0) instanceof J.Assignment) {
                // Replace all named arguments with a single catalog reference, preserving the prefix of the first argument
                Space prefixSpace = m.getArguments().get(0).getPrefix();
                return m.withArguments(singletonList(catalogReference(prefixSpace, Markers.EMPTY, entry)));
            }

            return m.withArguments(mapFirst(m.getArguments(), arg ->
                    (arg instanceof J.Literal && ((J.Literal) arg).getValue() instanceof String) || arg instanceof K.StringTemplate ?
                            catalogReference(arg.getPrefix(), Markers.EMPTY, entry) :
                            arg));
        }
    }

    private static class PropertiesFileVisitor extends PropertiesVisitor<ExecutionContext> {
        private final DependencyAccumulator acc;

        PropertiesFileVisitor(DependencyAccumulator acc) {
            this.acc = acc;
        }

        @Override
        public Properties visitFile(Properties.File file, ExecutionContext ctx) {
            Properties.File f = (Properties.File) super.visitFile(file, ctx);
            Properties.File mapped = f.withContent(ListUtils.map(f.getContent(), content -> {
                if (content instanceof Properties.Entry && acc.canRemoveProperty(((Properties.Entry) content).getKey())) {
                    return null;
                }
                return content;
            }));
            if (f != mapped) {
                return mapped.withContent(mapFirst(mapped.getContent(), c -> (Properties.Content) c.withPrefix("")));
            }
            return mapped;
        }
    }
}
