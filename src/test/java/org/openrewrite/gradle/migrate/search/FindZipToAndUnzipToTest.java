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

import org.junit.jupiter.api.Test;
import org.openrewrite.DocumentExample;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.gradle.Assertions.*;

class FindZipToAndUnzipToTest implements RewriteTest {
    private static final String ZIP = "/*~~(`zipTo` is deprecated in Gradle 9.9 and removed in Gradle 10: use a `Zip` task)~~>*/";
    private static final String UNZIP = "/*~~(`unzipTo` is deprecated in Gradle 9.9 and removed in Gradle 10: use a `Copy` task with `zipTree`, or an injected `ArchiveOperations` and `FileSystemOperations`)~~>*/";

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new FindZipToAndUnzipTo());
    }

    @DocumentExample
    @Test
    void importedFunctions() {
        rewriteRun(
                buildGradleKts(
                        """
                                import org.gradle.kotlin.dsl.support.unzipTo
                                import org.gradle.kotlin.dsl.support.zipTo

                                tasks.register("repack") {
                                    doLast {
                                        unzipTo(file("out"), file("in.zip"))
                                        zipTo(file("out.zip"), file("out"))
                                    }
                                }
                                """,
                        """
                                import org.gradle.kotlin.dsl.support.unzipTo
                                import org.gradle.kotlin.dsl.support.zipTo

                                tasks.register("repack") {
                                    doLast {
                                        %sunzipTo(file("out"), file("in.zip"))
                                        %szipTo(file("out.zip"), file("out"))
                                    }
                                }
                                """.formatted(UNZIP, ZIP)
                )
        );
    }

    @Test
    void wildcardImportInSettings() {
        rewriteRun(
                settingsGradleKts(
                        """
                                import org.gradle.kotlin.dsl.support.*

                                unzipTo(file("out"), file("in.zip"))
                                """,
                        """
                                import org.gradle.kotlin.dsl.support.*

                                %sunzipTo(file("out"), file("in.zip"))
                                """.formatted(UNZIP)
                )
        );
    }

    @Test
    void fullyQualifiedCall() {
        rewriteRun(
                buildGradleKts(
                        """
                                org.gradle.kotlin.dsl.support.zipTo(file("out.zip"), file("out"))
                                """,
                        """
                                %sorg.gradle.kotlin.dsl.support.zipTo(file("out.zip"), file("out"))
                                """.formatted(ZIP)
                )
        );
    }

    @Test
    void doNotMarkOtherPackageImport() {
        rewriteRun(
                buildGradleKts(
                        """
                                import com.example.zipTo

                                zipTo(file("out.zip"), file("out"))
                                """
                )
        );
    }

    @Test
    void doNotMarkWithoutImportOrInGroovy() {
        rewriteRun(
                buildGradleKts(
                        """
                                fun zipTo(a: String, b: String) = a + b

                                println(zipTo("a", "b"))
                                """
                ),
                buildGradle(
                        """
                                zipTo(file('out.zip'), file('out'))
                                """
                )
        );
    }
}
