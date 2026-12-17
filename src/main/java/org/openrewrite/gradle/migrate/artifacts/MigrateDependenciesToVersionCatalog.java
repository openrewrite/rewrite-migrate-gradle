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
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.marker.OmitParentheses;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JLeftPadded;
import org.openrewrite.java.tree.Space;
import org.openrewrite.kotlin.tree.K;
import org.openrewrite.marker.Markers;
import org.openrewrite.marker.SearchResult;
import org.openrewrite.maven.tree.GroupArtifact;
import org.openrewrite.maven.tree.GroupArtifactVersion;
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
import static java.util.Collections.singletonList;
import static org.openrewrite.internal.ListUtils.mapFirst;

@Value
@EqualsAndHashCode(callSuper = false)
public class MigrateDependenciesToVersionCatalog extends ScanningRecipe<MigrateDependenciesToVersionCatalog.DependencyAccumulator> {

    private static final MethodMatcher DEPENDENCY_DSL_MATCHER = new MethodMatcher("DependencyHandlerSpec *(..)");
    private static final MethodMatcher PROJECT_MATCHER = new MethodMatcher("DependencyHandlerSpec project(..)");
    private static final Pattern DEPENDENCY_STRING_PATTERN = Pattern.compile("([^:]+):([^:]+):([^:@]+)(@.+)?");
    private static final Pattern DEPENDENCY_MAP_PATTERN = Pattern.compile("group:\\s*['\"]([^'\"]+)['\"],\\s*name:\\s*['\"]([^'\"]+)['\"],\\s*version:\\s*['\"]([^'\"]+)['\"]");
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
        final Map<String, DependencyInfo> dependencies = new LinkedHashMap<>();
        final Set<String> configurations = new LinkedHashSet<>();
        final Set<String> propertyNamesToRemove = new LinkedHashSet<>();
        final Map<String, String> propertyValues = new LinkedHashMap<>();
        boolean catalogExists = false;
        final Map<String, CatalogEntry> existingLibraries = new LinkedHashMap<>();

        @Nullable
        Map<String, CatalogEntry> catalog;

        /**
         * Catalog entries keyed by {@code group:artifact}, preferring libraries of an existing catalog and otherwise holding the highest declared version under a unique alias.
         */
        Map<String, CatalogEntry> getCatalog() {
            if (catalog != null) {
                return catalog;
            }

            Map<String, DependencyInfo> highestDeclarations = new LinkedHashMap<>();
            for (DependencyInfo dep : dependencies.values()) {
                highestDeclarations.merge(dep.getGroupArtifact(), dep, (a, b) ->
                        new Version(resolveVersion(b.gav.getVersion())).compareTo(new Version(resolveVersion(a.gav.getVersion()))) > 0 ? b : a);
            }

            Map<String, Integer> artifactAliasCounts = new HashMap<>();
            for (DependencyInfo dep : highestDeclarations.values()) {
                artifactAliasCounts.merge(toAlias(dep.gav.getArtifactId()), 1, Integer::sum);
            }

            Set<String> existingAliases = new HashSet<>();
            for (CatalogEntry existing : existingLibraries.values()) {
                existingAliases.add(existing.alias);
            }
            Set<String> usedAliases = new HashSet<>(existingAliases);
            for (DependencyInfo dep : highestDeclarations.values()) {
                String artifactAlias = toAlias(dep.gav.getArtifactId());
                if (artifactAliasCounts.get(artifactAlias) == 1) {
                    usedAliases.add(artifactAlias);
                }
            }

            catalog = new LinkedHashMap<>();
            for (DependencyInfo dep : highestDeclarations.values()) {
                String group = dep.gav.getGroupId();
                String artifact = dep.gav.getArtifactId();
                String artifactAlias = toAlias(artifact);
                CatalogEntry existing = existingLibraries.get(dep.getGroupArtifact());
                if (existing != null) {
                    catalog.put(dep.getGroupArtifact(), existing);
                    continue;
                }
                String alias = artifactAliasCounts.get(artifactAlias) == 1 && !existingAliases.contains(artifactAlias) ?
                        artifactAlias :
                        uniqueAlias(usedAliases, qualifiedAlias(group, artifact, true), qualifiedAlias(group, artifact, false));
                catalog.put(dep.getGroupArtifact(), new CatalogEntry(group, artifact, resolveVersion(dep.gav.getVersion()), alias));
            }
            return catalog;
        }

        /**
         * Catalog entry that a declaration can reference without changing the version it resolves to.
         */
        @Nullable
        CatalogEntry findEntry(@Nullable String group, @Nullable String artifact, @Nullable String version) {
            if (group == null || artifact == null || version == null) {
                return null;
            }
            CatalogEntry entry = getCatalog().get(group + ":" + artifact);
            return entry != null && entry.version.equals(resolveVersion(version)) ? entry : null;
        }

        /**
         * Whether a version property can be removed because no declaration that stays in place still references it.
         */
        boolean canRemoveProperty(String name) {
            if (!propertyNamesToRemove.contains(name)) {
                return false;
            }
            for (DependencyInfo dep : dependencies.values()) {
                if (name.equals(dep.gav.getVersion()) && findEntry(dep.gav.getGroupId(), dep.gav.getArtifactId(), dep.gav.getVersion()) == null) {
                    return false;
                }
            }
            return true;
        }

        String resolveVersion(String version) {
            return propertyValues.getOrDefault(version, version);
        }
    }

    static class DependencyInfo {
        final GroupArtifactVersion gav;

        DependencyInfo(String group, String artifact, String version) {
            this.gav = new GroupArtifactVersion(group, artifact, version);
        }

        String getGroupArtifact() {
            return gav.getGroupId() + ":" + gav.getArtifactId();
        }
    }

    @Value
    static class CatalogEntry {
        String group;
        String artifact;
        String version;
        String alias;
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
     * Finds the catalog entry for the dependency declared by the method invocation at the cursor.
     */
    private static @Nullable CatalogEntry findCatalogEntry(Cursor cursor, DependencyAccumulator acc) {
        return new GradleDependency.Matcher().get(cursor)
                .map(dep -> acc.findEntry(dep.getDeclaredGroupId(), dep.getDeclaredArtifactId(), dep.getDeclaredVersion()))
                .orElse(null);
    }

    private static void collectExistingLibraries(SourceFile catalogFile, DependencyAccumulator acc) {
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
                        acc.existingLibraries.put(ga.getGroupId() + ":" + ga.getArtifactId(),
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

    private static boolean isCoordinateKey(Expression key) {
        String name = key instanceof J.Literal ? String.valueOf(((J.Literal) key).getValue()) :
                key instanceof J.Identifier ? ((J.Identifier) key).getSimpleName() :
                        null;
        return "group".equals(name) || "name".equals(name) || "version".equals(name);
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
                            SourceFile sourceFile = (SourceFile) tree;
                            Path path = sourceFile.getSourcePath();
                            if (path.endsWith(GRADLE_PROPERTIES) || path.endsWith(CATALOG_PATH)) {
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

                // Check if version catalog already exists
                if (sourceFile.getSourcePath().endsWith(CATALOG_PATH)) {
                    acc.catalogExists = true;
                    collectExistingLibraries(sourceFile, acc);
                    return tree;
                }

                // Parse gradle.properties to extract property values
                if (sourceFile.getSourcePath().endsWith(GRADLE_PROPERTIES) && sourceFile instanceof Properties.File) {
                    Properties.File propertiesFile = (Properties.File) sourceFile;
                    for (Properties.Content content : propertiesFile.getContent()) {
                        if (content instanceof Properties.Entry) {
                            Properties.Entry entry = (Properties.Entry) content;
                            acc.propertyValues.put(entry.getKey(), entry.getValue().getText());
                        }
                    }
                    return tree;
                }

                // Scan Gradle files for dependencies
                if (sourceFile.getSourcePath().toString().endsWith(".gradle")) {
                    // Extract property references from source text (handles GStrings)
                    String sourceText = sourceFile.printAll();
                    Pattern propRefPattern = Pattern.compile("\\$\\{?([a-zA-Z][a-zA-Z0-9_]*)\\}?");
                    Matcher propMatcher = propRefPattern.matcher(sourceText);
                    while (propMatcher.find()) {
                        String propName = propMatcher.group(1);
                        acc.propertyNamesToRemove.add(propName);
                    }

                    GradleDependency.Matcher matcher = new GradleDependency.Matcher();
                    return matcher.asVisitor((dep, ctx2) -> {
                        if (!PROJECT_MATCHER.matches(dep.getTree())) {
                            String groupId = dep.getDeclaredGroupId();
                            String artifactId = dep.getDeclaredArtifactId();
                            String version = dep.getDeclaredVersion();
                            String configurationName = dep.getConfigurationName();

                            if (groupId != null && artifactId != null && version != null) {
                                acc.configurations.add(configurationName);

                                String versionVariable = dep.getVersionVariable();
                                if (versionVariable != null) {
                                    acc.propertyNamesToRemove.add(versionVariable);
                                }

                                String depKey = groupId + ":" + artifactId + ":" + version;
                                DependencyInfo depInfo = new DependencyInfo(groupId, artifactId, version);
                                acc.dependencies.put(depKey, depInfo);
                            }
                        }
                        return dep.getTree();
                    }).visitNonNull(sourceFile, ctx);
                }

                // Scan Kotlin Gradle files for dependencies
                if (sourceFile.getSourcePath().toString().endsWith(".gradle.kts")) {
                    // Extract property references from source text (handles Kotlin string templates)
                    String sourceText = sourceFile.printAll();
                    Pattern propRefPattern = Pattern.compile("\\$\\{?([a-zA-Z][a-zA-Z0-9_]*)\\}?");
                    Matcher propMatcher = propRefPattern.matcher(sourceText);
                    while (propMatcher.find()) {
                        String propName = propMatcher.group(1);
                        acc.propertyNamesToRemove.add(propName);
                    }

                    GradleDependency.Matcher matcher = new GradleDependency.Matcher();
                    return matcher.asVisitor((dep, ctx2) -> {
                        if (!PROJECT_MATCHER.matches(dep.getTree()) && !"project".equals(dep.getTree().getSimpleName())) {
                            String groupId = dep.getDeclaredGroupId();
                            String artifactId = dep.getDeclaredArtifactId();
                            String version = dep.getDeclaredVersion();
                            String configurationName = dep.getConfigurationName();

                            if (groupId != null && artifactId != null && version != null) {
                                acc.configurations.add(configurationName);

                                String versionVariable = dep.getVersionVariable();
                                if (versionVariable != null) {
                                    acc.propertyNamesToRemove.add(versionVariable);
                                }

                                String depKey = groupId + ":" + artifactId + ":" + version;
                                DependencyInfo depInfo = new DependencyInfo(groupId, artifactId, version);
                                acc.dependencies.put(depKey, depInfo);
                            }
                        }
                        return dep.getTree();
                    }).visitNonNull(sourceFile, ctx);
                }

                return tree;
            }
        });
    }

    @Override
    public Collection<? extends SourceFile> generate(DependencyAccumulator acc, ExecutionContext ctx) {
        // Check if we should skip generation
        if (acc.dependencies.isEmpty() || acc.catalogExists) {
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
        if (acc.dependencies.isEmpty()) {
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

    private class GradleFileVisitor extends GroovyIsoVisitor<ExecutionContext> {
        private final DependencyAccumulator acc;

        GradleFileVisitor(DependencyAccumulator acc) {
            this.acc = acc;
        }

        @Override
        public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
            J.MethodInvocation m = super.visitMethodInvocation(method, ctx);

            // Skip project dependencies
            if (PROJECT_MATCHER.matches(m)) {
                return m;
            }

            // Check if this is a dependency DSL method call
            if (!DEPENDENCY_DSL_MATCHER.matches(m)) {
                return m;
            }

            if (m.getArguments().isEmpty() || !acc.configurations.contains(m.getSimpleName())) {
                return m;
            }

            CatalogEntry entry = findCatalogEntry(getCursor(), acc);
            if (entry == null || !hasOnlyCoordinates(m)) {
                return m;
            }

            if (m.getArguments().get(0) instanceof G.MapEntry) {
                // Replace all map entries with a single catalog reference, preserving the prefix of the first argument
                Space prefixSpace = m.getArguments().get(0).getPrefix();
                return m.withArguments(singletonList(catalogReference(prefixSpace, new Markers(Tree.randomId(), singletonList(new OmitParentheses(Tree.randomId()))), entry)));
            }

            return m.withArguments(mapFirst(m.getArguments(), arg -> transformDependencyToVersionCatalog(arg, m, entry)));
        }

        private Expression transformDependencyToVersionCatalog(Expression arg, J.MethodInvocation methodInvocation, CatalogEntry entry) {
            // Only omit parentheses if this is the only argument (no closure following)
            boolean hasMultipleArgs = methodInvocation.getArguments().size() > 1;

            if ((arg instanceof J.Literal && ((J.Literal) arg).getValue() instanceof String) || arg instanceof G.GString) {
                Expression catalogRef = JavaTemplate.apply("libs.#{}", new Cursor(getCursor(), arg), arg.getCoordinates().replace(), entry.alias.replace('-', '.'));
                catalogRef = catalogRef.withPrefix(arg.getPrefix());
                if (!hasMultipleArgs) {
                    catalogRef = catalogRef.withMarkers(catalogRef.getMarkers().add(new OmitParentheses(Tree.randomId())));
                }
                return catalogRef;
            } else if (arg instanceof G.MapLiteral) {
                Markers markers = hasMultipleArgs ?
                        Markers.EMPTY :
                        new Markers(Tree.randomId(), singletonList(new OmitParentheses(Tree.randomId())));
                return catalogReference(arg.getPrefix(), markers, entry);
            }

            return arg;
        }
    }

    private class KotlinGradleFileVisitor extends JavaIsoVisitor<ExecutionContext> {
        private final DependencyAccumulator acc;
        private boolean removedPropertyDelegations = false;

        KotlinGradleFileVisitor(DependencyAccumulator acc) {
            this.acc = acc;
        }

        @Override
        public  J.@Nullable VariableDeclarations visitVariableDeclarations(J.VariableDeclarations multiVariable, ExecutionContext ctx) {
            J.VariableDeclarations vd = super.visitVariableDeclarations(multiVariable, ctx);

            // Check if this is a Kotlin property delegation (val propertyName: String by project)
            // The property name should be in our list of properties to remove
            for (J.VariableDeclarations.NamedVariable variable : vd.getVariables()) {
                String propertyName = variable.getSimpleName();
                if (acc.canRemoveProperty(propertyName)) {
                    // Check if this looks like a property delegation by checking the initializer
                    // For Kotlin property delegations, the initializer is typically an identifier (e.g., "project")
                    if (variable.getInitializer() instanceof J.Identifier) {
                        J.Identifier init = (J.Identifier) variable.getInitializer();
                        // If it's "project", this is likely a "by project" delegation
                        if ("project".equals(init.getSimpleName())) {
                            // Mark that we removed a property delegation
                            removedPropertyDelegations = true;
                            // Return null to remove this variable declaration
                            return null;
                        }
                    }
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

            // Skip project dependencies
            // Use MethodMatcher if type attribution is available, otherwise check by name
            if (m.getMethodType() != null && PROJECT_MATCHER.matches(m)) {
                return m;
            } else if (m.getMethodType() == null && "project".equals(m.getSimpleName())) {
                // Without type attribution, check method name directly
                return m;
            }

            // Only check DEPENDENCY_DSL_MATCHER if type attribution is available
            if (m.getMethodType() != null && !DEPENDENCY_DSL_MATCHER.matches(m)) {
                return m;
            }

            if (m.getArguments().isEmpty() || !acc.configurations.contains(m.getSimpleName())) {
                return m;
            }

            CatalogEntry entry = findCatalogEntry(getCursor(), acc);
            if (entry == null || !hasOnlyCoordinates(m)) {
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

    private class PropertiesFileVisitor extends PropertiesVisitor<ExecutionContext> {
        private final DependencyAccumulator acc;

        PropertiesFileVisitor(DependencyAccumulator acc) {
            this.acc = acc;
        }

        @Override
        public Properties visitFile(Properties.File file, ExecutionContext ctx) {
            Properties.File f = (Properties.File) super.visitFile(file, ctx);
            if (acc.propertyNamesToRemove.isEmpty()) {
                return f;
            }
            Properties.File mapped = f.withContent(ListUtils.map(f.getContent(), content -> {
                if (content instanceof Properties.Entry) {
                    Properties.Entry entry = (Properties.Entry) content;
                    if (acc.canRemoveProperty(entry.getKey())) {
                        return null; // Remove this entry
                    }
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
