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
package org.openrewrite.gradle.migrate.internal;

import org.jspecify.annotations.Nullable;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Tree;
import org.openrewrite.TreeVisitor;
import org.openrewrite.groovy.tree.G;
import org.openrewrite.java.tree.J;
import org.openrewrite.kotlin.tree.K;
import org.openrewrite.marker.SearchResult;

public final class GradleBuildLogic {

    private GradleBuildLogic() {
    }

    /// A precondition for a recipe that reads plugin sources as well as build and settings scripts, and so cannot
    /// keep to `IsBuildGradle` and `IsSettingsGradle`. It accepts Groovy, Kotlin and Java source files, the
    /// languages Gradle build logic is written in. Without it, a `JavaVisitor` is adapted to every language whose
    /// tree is built on Java's, such as C#, Ruby, JavaScript and Python, and a recipe that matches a call by its
    /// name alone, as one has to in a script parsed without types, changes those files too.
    public static TreeVisitor<?, ExecutionContext> isScriptOrPluginSource() {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (tree instanceof G.CompilationUnit || tree instanceof K.CompilationUnit || tree instanceof J.CompilationUnit) {
                    return SearchResult.found(tree);
                }
                return tree;
            }
        };
    }
}
