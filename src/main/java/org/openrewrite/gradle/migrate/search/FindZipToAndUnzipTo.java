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
package org.openrewrite.gradle.migrate.search;

import lombok.EqualsAndHashCode;
import lombok.Value;
import org.jspecify.annotations.Nullable;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.gradle.IsBuildGradle;
import org.openrewrite.gradle.IsSettingsGradle;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaSourceFile;
import org.openrewrite.marker.SearchResult;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

@Value
@EqualsAndHashCode(callSuper = false)
public class FindZipToAndUnzipTo extends Recipe {

    private static final String PACKAGE = "org.gradle.kotlin.dsl.support";
    private static final String ZIP_TO = "zipTo";
    private static final Set<String> FUNCTIONS = new HashSet<>(Arrays.asList(ZIP_TO, "unzipTo"));

    String displayName = "Find Kotlin DSL `zipTo` and `unzipTo` calls";

    String description = "`org.gradle.kotlin.dsl.support.zipTo` and `unzipTo` are deprecated in Gradle 9.9 and will be removed in Gradle 10. " +
            "They run immediately, either while the build is configured or inside a task action, whereas the replacements are a `Zip` task, " +
            "a `Copy` task with `zipTree`, or an injected `ArchiveOperations` and `FileSystemOperations`. Which one fits depends on when " +
            "the call runs and what consumes the result, which takes a person to decide. Kotlin only, as the functions are not available to Groovy scripts. " +
            "See the [Gradle upgrade guide](https://docs.gradle.org/9.9.3/userguide/upgrading_version_9.html#kotlin_dsl_zip_functions) for more information.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(Preconditions.or(new IsBuildGradle<>(), new IsSettingsGradle<>()), new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                String function = deprecatedFunctionCalled(m);
                if (function == null) {
                    return m;
                }
                String replacement = ZIP_TO.equals(function) ?
                        "a `Zip` task" :
                        "a `Copy` task with `zipTree`, or an injected `ArchiveOperations` and `FileSystemOperations`";
                return SearchResult.found(m, "`" + function + "` is deprecated in Gradle 9.9 and removed in Gradle 10: use " + replacement);
            }

            private @Nullable String deprecatedFunctionCalled(J.MethodInvocation m) {
                String name = m.getSimpleName();
                if (m.getSelect() != null) {
                    return FUNCTIONS.contains(name) && PACKAGE.equals(compact(m.getSelect())) ? name : null;
                }
                for (J.Import anImport : getCursor().firstEnclosingOrThrow(JavaSourceFile.class).getImports()) {
                    String qualid = compact(anImport.getQualid());
                    if (!qualid.startsWith(PACKAGE + ".")) {
                        continue;
                    }
                    String imported = qualid.substring(PACKAGE.length() + 1);
                    if ("*".equals(imported) && FUNCTIONS.contains(name)) {
                        return name;
                    }
                    J.Identifier alias = anImport.getAlias();
                    if (FUNCTIONS.contains(imported) && name.equals(alias == null ? imported : alias.getSimpleName())) {
                        return imported;
                    }
                }
                return null;
            }

            private String compact(J j) {
                return j.printTrimmed(getCursor()).replaceAll("\\s", "");
            }
        });
    }
}
