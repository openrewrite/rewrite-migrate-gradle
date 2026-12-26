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

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.openrewrite.DocumentExample;
import org.openrewrite.gradle.marker.GradleProject;
import org.openrewrite.groovy.tree.G;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;
import org.openrewrite.test.SourceSpec;

import java.util.function.Consumer;

import static org.openrewrite.gradle.Assertions.*;

class AddRootProjectNameTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new AddRootProjectName(null));
    }

    /// The name is Gradle's own, read from the `GradleProject` marker, so writing it changes nothing about how the
    /// build resolves â€” it pins what the directory name was already supplying.
    private static Consumer<SourceSpec<G.CompilationUnit>> named(String name) {
        return spec -> spec.markers(GradleProject.builder()
                .name(name)
                .path(":")
                .build());
    }

    @DocumentExample("Pin the root project name that the directory name was supplying")
    @Test
    void addsRootProjectName() {
        rewriteRun(
                buildGradle("plugins { id 'java' }", named("my-service")),
                settingsGradle(
                        "",
                        "rootProject.name = 'my-service'\n"
                )
        );
    }

    @Test
    void addsRootProjectNameToKotlinDsl() {
        rewriteRun(
                buildGradle("plugins { id 'java' }", named("my-service")),
                settingsGradleKts(
                        "",
                        "rootProject.name = \"my-service\"\n"
                )
        );
    }

    @Test
    void insertsAfterPluginManagement() {
        rewriteRun(
                buildGradle("plugins { id 'java' }", named("my-service")),
                settingsGradle(
                        """
                                pluginManagement {
                                    repositories {
                                        gradlePluginPortal()
                                    }
                                }
                                """,
                        """
                                pluginManagement {
                                    repositories {
                                        gradlePluginPortal()
                                    }
                                }

                                rootProject.name = 'my-service'
                                """
                )
        );
    }

    @Test
    void insertsAfterPluginManagementAndPlugins() {
        rewriteRun(
                buildGradle("plugins { id 'java' }", named("my-service")),
                settingsGradle(
                        """
                                pluginManagement {
                                    repositories {
                                        gradlePluginPortal()
                                    }
                                }

                                plugins {
                                    id 'org.gradle.toolchains.foojay-resolver-convention' version '1.0.0'
                                }

                                include 'api'
                                """,
                        """
                                pluginManagement {
                                    repositories {
                                        gradlePluginPortal()
                                    }
                                }

                                plugins {
                                    id 'org.gradle.toolchains.foojay-resolver-convention' version '1.0.0'
                                }

                                rootProject.name = 'my-service'

                                include 'api'
                                """
                )
        );
    }

    @Test
    void insertsAfterPluginsBlockWithoutPluginManagement() {
        rewriteRun(
                buildGradle("plugins { id 'java' }", named("my-service")),
                settingsGradle(
                        """
                                plugins {
                                    id 'org.gradle.toolchains.foojay-resolver-convention' version '1.0.0'
                                }
                                """,
                        """
                                plugins {
                                    id 'org.gradle.toolchains.foojay-resolver-convention' version '1.0.0'
                                }

                                rootProject.name = 'my-service'
                                """
                )
        );
    }

    @Test
    void explicitOptionWinsOverTheMarker() {
        rewriteRun(
                spec -> spec.recipe(new AddRootProjectName("chosen-name")),
                buildGradle("plugins { id 'java' }", named("my-service")),
                settingsGradle(
                        "",
                        "rootProject.name = 'chosen-name'\n"
                )
        );
    }

    @Test
    void createsSettingsForARootBuildWithNone() {
        rewriteRun(
                buildGradle("plugins { id 'java' }", named("my-service")),
                settingsGradle(
                        doesNotExist(),
                        """
                                rootProject.name = 'my-service'
                                """
                )
        );
    }

    @Nested
    class NoChange {

        @Test
        void noChangeWhenAlreadyNamed() {
            rewriteRun(
                    buildGradle("plugins { id 'java' }", named("my-service")),
                    settingsGradle("rootProject.name = 'something-else'\n")
            );
        }

        /// Without the marker there is no way to know the name Gradle is inferring, and guessing one would rename the
        /// project rather than pin it.
        @Test
        void noChangeWhenNameIsUnknown() {
            rewriteRun(
                    buildGradle("plugins { id 'java' }"),
                    settingsGradle("")
            );
        }

        @Test
        void doNotCreateSettingsForANestedBuild() {
            rewriteRun(
                    // Its own build, with its own root project, which the repository root's name does not describe
                    buildGradle(
                            "plugins { id 'java' }",
                            spec -> spec.path("samples/hello/build.gradle").markers(GradleProject.builder()
                                    .name("hello")
                                    .path(":")
                                    .build())
                    )
            );
        }
    }
}
