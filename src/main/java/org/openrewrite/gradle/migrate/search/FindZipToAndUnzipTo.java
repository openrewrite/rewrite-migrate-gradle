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
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.gradle.IsBuildGradle;
import org.openrewrite.gradle.IsSettingsGradle;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.tree.J;
import org.openrewrite.marker.SearchResult;

@Value
@EqualsAndHashCode(callSuper = false)
public class FindZipToAndUnzipTo extends Recipe {

    private static final String PACKAGE = "org.gradle.kotlin.dsl.support";

    String displayName = "Find Kotlin DSL `zipTo` and `unzipTo` calls";

    String description = "`org.gradle.kotlin.dsl.support.zipTo` and `unzipTo` are deprecated in Gradle 9.9 and will be removed in Gradle 10. " +
            "They run immediately, either while the build is configured or inside a task action, whereas the replacements are a `Zip` task, " +
            "a `Copy` task with `zipTree`, or an injected `ArchiveOperations` and `FileSystemOperations`. Which one fits depends on when " +
            "the call runs and what consumes the result, which takes a person to decide. Kotlin only, as the functions are not available to Groovy scripts. " +
            "See the [Gradle upgrade guide](https://docs.gradle.org/9.9.3/userguide/upgrading_version_9.html#kotlin_dsl_zip_functions) for more information.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(Preconditions.or(new IsBuildGradle<>(), new IsSettingsGradle<>()), new JavaIsoVisitor<ExecutionContext>() {
            private boolean zipToImported;
            private boolean unzipToImported;

            @Override
            public J.Import visitImport(J.Import anImport, ExecutionContext ctx) {
                String qualid = anImport.getQualid().printTrimmed(getCursor()).replaceAll("\\s", "");
                if (qualid.equals(PACKAGE + ".zipTo") || qualid.equals(PACKAGE + ".*")) {
                    zipToImported = true;
                }
                if (qualid.equals(PACKAGE + ".unzipTo") || qualid.equals(PACKAGE + ".*")) {
                    unzipToImported = true;
                }
                return anImport;
            }

            @Override
            public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                String name = m.getSimpleName();
                if (!"zipTo".equals(name) && !"unzipTo".equals(name)) {
                    return m;
                }
                boolean imported = "zipTo".equals(name) ? zipToImported : unzipToImported;
                boolean qualified = m.getSelect() != null &&
                        m.getSelect().printTrimmed(getCursor()).replaceAll("\\s", "").equals(PACKAGE);
                if ((m.getSelect() == null && imported) || qualified) {
                    String replacement = "zipTo".equals(name) ?
                            "a `Zip` task" :
                            "a `Copy` task using `zipTree`, or an injected `ArchiveOperations` and `FileSystemOperations`";
                    return SearchResult.found(m, "`" + name + "` is deprecated in Gradle 9.9 and removed in Gradle 10: use " + replacement);
                }
                return m;
            }
        });
    }
}
