/*
 * Copyright 2026 the original author or authors.
 * <p>
 * Licensed under the Moderne Source Available License (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 * <p>
 * https://docs.moderne.io/licensing/moderne-source-available-license
 * <p>
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.openrewrite.gradle.migrate.settings;

import lombok.EqualsAndHashCode;
import lombok.Value;
import org.jspecify.annotations.Nullable;
import org.openrewrite.*;
import org.openrewrite.gradle.GradleParser;
import org.openrewrite.gradle.marker.GradleProject;
import org.openrewrite.groovy.tree.G;
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaSourceFile;
import org.openrewrite.java.tree.Space;
import org.openrewrite.java.tree.Statement;
import org.openrewrite.kotlin.tree.K;
import org.openrewrite.tree.ParseError;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;

import static java.util.Collections.singletonList;

@Value
@EqualsAndHashCode(callSuper = false)
public class MoveRepositoriesToSettings extends ScanningRecipe<MoveRepositoriesToSettings.Accumulator> {

    String displayName = "Declare dependency repositories in the settings file";

    String description = "Move a build script's top-level `repositories` block into `dependencyResolutionManagement` in the " +
               "settings file, so the build has one place that says where dependencies come from and a project " +
               "cannot quietly resolve from somewhere the rest of the build does not. Deliberately narrow, because " +
               "the risk is all in the cases it declines: a build with more than one project is left alone, since " +
               "hoisting one project's repositories applies them to every project and can change which repository a " +
               "coordinate resolves from; `buildscript` repositories resolve the build's own classpath, which " +
               "`dependencyResolutionManagement` does not serve; `publishing` repositories are where artifacts go " +
               "rather than where dependencies come from; and a block inside `allprojects` or `subprojects` is " +
               "multi-project configuration whatever the build looks like today. A project that resolves from more " +
               "repositories than the block declares, as when a plugin adds some, is left alone too, since Gradle " +
               "ignores the repositories in settings for any project that has its own. A settings file that already " +
               "declares `dependencyResolutionManagement` is left for a person to merge. See the " +
               "[Gradle best practice](https://docs.gradle.org/current/userguide/best_practices_dependencies.html#set_up_repositories_in_settings).";

    Duration estimatedEffortPerOccurrence = Duration.ofMinutes(10);

    public static class Accumulator {
        boolean settingsExist;
        boolean multiProject;
        boolean settingsManagesResolution;
        boolean pluginsAddRepositories;
        boolean multipleRepositoriesBlocks;

        @Nullable
        String repositoriesSource;

        boolean eligible() {
            return settingsExist && !multiProject && !settingsManagesResolution && !pluginsAddRepositories &&
                   !multipleRepositoriesBlocks && repositoriesSource != null;
        }
    }

    @Override
    public Accumulator getInitialValue(ExecutionContext ctx) {
        return new Accumulator();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Accumulator acc) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (!(tree instanceof SourceFile) || ((SourceFile) tree).getSourcePath().getParent() != null) {
                    return tree;
                }
                SourceFile s = (SourceFile) tree;

                if (isSettings(s) && s instanceof JavaSourceFile) {
                    acc.settingsExist = true;
                    new JavaIsoVisitor<Integer>() {
                        @Override
                        public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, Integer p) {
                            if ("include".equals(method.getSimpleName())) {
                                acc.multiProject = true;
                            } else if ("dependencyResolutionManagement".equals(method.getSimpleName())) {
                                acc.settingsManagesResolution = true;
                            }
                            return super.visitMethodInvocation(method, p);
                        }
                    }.visit(s, 0);
                    return tree;
                }

                if (isBuildScript(s) && s instanceof JavaSourceFile) {
                    for (Statement statement : topLevelStatements((JavaSourceFile) s)) {
                        if (isRepositories(statement)) {
                            if (acc.repositoriesSource != null) {
                                acc.multipleRepositoriesBlocks = true;
                            }
                            // Printed here, where the cursor still gives the block its indentation context
                            acc.repositoriesSource = statement.printTrimmed(new Cursor(null, s));
                            // A project that has any repository of its own ignores those in settings. When the
                            // project resolves from more repositories than the block declares, a plugin or another
                            // block adds them, and the moved ones would silently stop being used.
                            int declared = declaredMavenRepositories((J.MethodInvocation) statement);
                            s.getMarkers().findFirst(GradleProject.class).ifPresent(project -> {
                                if (project.getMavenRepositories().size() > declared) {
                                    acc.pluginsAddRepositories = true;
                                }
                            });
                        }
                    }
                }
                return tree;
            }
        };
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Accumulator acc) {
        return new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public @Nullable J visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (!acc.eligible() || !(tree instanceof JavaSourceFile)) {
                    return (J) tree;
                }
                JavaSourceFile cu = (JavaSourceFile) tree;
                if (cu.getSourcePath().getParent() != null) {
                    return cu;
                }

                if (isSettings(cu)) {
                    Statement managed = parseStatement(cu.getSourcePath(),
                            "dependencyResolutionManagement {\n" + indent(acc.repositoriesSource) + "\n}", ctx);
                    return managed == null ? cu : append(cu, managed);
                }
                if (isBuildScript(cu)) {
                    return withoutTopLevelRepositories(cu);
                }
                return cu;
            }
        };
    }

    /**
     * Indent the block one level more, by the indentation the build file used inside it.
     */
    private static String indent(@Nullable String source) {
        if (source == null) {
            return "";
        }
        String[] lines = source.split("\n", -1);
        String unit = indentationUnit(lines);
        StringBuilder indented = new StringBuilder();
        for (String line : lines) {
            if (indented.length() > 0) {
                indented.append('\n');
            }
            indented.append(line.isEmpty() ? line : unit + line);
        }
        return indented.toString();
    }

    /**
     * The block is printed with its first line at column 0, so the shallowest indented line after it is one level.
     */
    private static String indentationUnit(String[] lines) {
        String unit = null;
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i];
            int width = 0;
            while (width < line.length() && (line.charAt(width) == ' ' || line.charAt(width) == '\t')) {
                width++;
            }
            boolean insideBlockComment = width < line.length() && line.charAt(width) == '*';
            if (width > 0 && width < line.length() && !insideBlockComment && (unit == null || width < unit.length())) {
                unit = line.substring(0, width);
            }
        }
        return unit == null ? "    " : unit;
    }

    private static boolean isSettings(SourceFile s) {
        String path = s.getSourcePath().toString();
        return path.endsWith("settings.gradle") || path.endsWith("settings.gradle.kts");
    }

    private static boolean isBuildScript(SourceFile s) {
        String path = s.getSourcePath().toString();
        return path.endsWith("build.gradle") || path.endsWith("build.gradle.kts");
    }

    /**
     * Only a block at the top level of the script; one nested in `buildscript`, `publishing`, `allprojects` or
     * `subprojects` is deliberately not reached.
     */
    private static boolean isRepositories(Statement statement) {
        return statement instanceof J.MethodInvocation &&
               "repositories".equals(((J.MethodInvocation) statement).getSimpleName());
    }

    private static JavaSourceFile withoutTopLevelRepositories(JavaSourceFile cu) {
        return mapStatements(cu, statements -> ListUtils.filter(statements, s -> !isRepositories(s)));
    }

    /**
     * Leaves out `flatDir` and `ivy` repositories, which the `GradleProject` marker does not list.
     */
    private static int declaredMavenRepositories(J.MethodInvocation repositories) {
        AtomicInteger declared = new AtomicInteger();
        new JavaIsoVisitor<AtomicInteger>() {
            @Override
            public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, AtomicInteger count) {
                if (method == repositories) {
                    return super.visitMethodInvocation(method, count);
                }
                if (!"flatDir".equals(method.getSimpleName()) && !"ivy".equals(method.getSimpleName())) {
                    count.incrementAndGet();
                }
                return method;
            }
        }.visit(repositories, declared);
        return declared.get();
    }

    private static @Nullable Statement parseStatement(Path path, String source, ExecutionContext ctx) {
        return GradleParser.builder().build()
                .parseInputs(singletonList(Parser.Input.fromString(path, source)), null, ctx)
                .findFirst()
                .map(parsed -> {
                    if (parsed instanceof ParseError) {
                        throw ((ParseError) parsed).toException();
                    }
                    List<Statement> statements = parsed instanceof G.CompilationUnit ?
                            ((G.CompilationUnit) parsed).getStatements() :
                            ((K.CompilationUnit) parsed).getStatements();
                    Statement first = statements.get(0);
                    // A Kotlin script wraps its statements in a block; a Groovy one does not
                    return first instanceof J.Block ? ((J.Block) first).getStatements().get(0) : first;
                })
                .orElse(null);
    }

    private static JavaSourceFile append(JavaSourceFile cu, Statement statement) {
        if (SettingsScripts.isEmpty(cu)) {
            return SettingsScripts.withOnlyStatement(cu, statement);
        }
        return mapStatements(cu, statements ->
                ListUtils.<Statement>concat(statements, statement.withPrefix(Space.format("\n\n"))));
    }

    private static List<Statement> topLevelStatements(JavaSourceFile cu) {
        if (cu instanceof G.CompilationUnit) {
            return ((G.CompilationUnit) cu).getStatements();
        }
        List<Statement> statements = ((K.CompilationUnit) cu).getStatements();
        // A Kotlin script's statements live in the block that is its first statement
        return !statements.isEmpty() && statements.get(0) instanceof J.Block ?
                ((J.Block) statements.get(0)).getStatements() :
                statements;
    }

    private static JavaSourceFile mapStatements(JavaSourceFile cu, UnaryOperator<List<Statement>> mapper) {
        if (cu instanceof G.CompilationUnit) {
            G.CompilationUnit g = (G.CompilationUnit) cu;
            return g.withStatements(mapper.apply(g.getStatements()));
        }
        K.CompilationUnit k = (K.CompilationUnit) cu;
        if (k.getStatements().isEmpty() || !(k.getStatements().get(0) instanceof J.Block)) {
            return cu;
        }
        return k.withStatements(ListUtils.mapFirst(k.getStatements(), b -> {
            J.Block block = (J.Block) b;
            return block.withStatements(mapper.apply(block.getStatements()));
        }));
    }
}
