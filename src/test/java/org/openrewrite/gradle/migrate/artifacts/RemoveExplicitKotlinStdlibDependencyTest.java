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
package org.openrewrite.gradle.migrate.artifacts;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.openrewrite.DocumentExample;
import org.openrewrite.gradle.marker.GradleProject;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.gradle.Assertions.buildGradle;
import static org.openrewrite.gradle.Assertions.buildGradleKts;
import static org.openrewrite.properties.Assertions.properties;

class RemoveExplicitKotlinStdlibDependencyTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        // A hand-built marker rather than withToolingApi(): the plugin version is read from the plugins
        // block, and Gradle 9 cannot configure a project applying a Kotlin plugin old enough to test the 1.4 guard.
        spec.recipe(new RemoveExplicitKotlinStdlibDependency())
                .allSources(source -> source.markers(GradleProject.builder()
                        .name("project")
                        .path(":")
                        .build()));
    }

    @DocumentExample("Remove the redundant Kotlin standard library declaration")
    @Test
    void removesStdlibWhenKotlinPluginApplied() {
        rewriteRun(
                buildGradle(
                        """
                                plugins {
                                    id 'org.jetbrains.kotlin.jvm' version '2.0.21'
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation 'org.jetbrains.kotlin:kotlin-stdlib:2.0.21'
                                    implementation 'com.google.guava:guava:33.0.0-jre'
                                }
                                """,
                        """
                                plugins {
                                    id 'org.jetbrains.kotlin.jvm' version '2.0.21'
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation 'com.google.guava:guava:33.0.0-jre'
                                }
                                """
                )
        );
    }

    @Test
    void removesStdlibVariant() {
        rewriteRun(
                buildGradle(
                        """
                                plugins {
                                    id 'org.jetbrains.kotlin.jvm' version '2.0.21'
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation 'org.jetbrains.kotlin:kotlin-stdlib-jdk8:2.0.21'
                                }
                                """,
                        """
                                plugins {
                                    id 'org.jetbrains.kotlin.jvm' version '2.0.21'
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                }
                                """
                )
        );
    }

    /// The `kotlin("jvm")` shorthand names no plugin id in the script, so this only resolves through the
    /// `GradleProject` marker, where Gradle has already expanded it to `org.jetbrains.kotlin.jvm`.
    @Test
    void removesStdlibWhenPluginAppliedWithKotlinShorthand() {
        rewriteRun(
                buildGradleKts(
                        """
                                plugins {
                                    kotlin("jvm") version "2.0.21"
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation("org.jetbrains.kotlin:kotlin-stdlib:2.0.21")
                                    implementation("com.google.guava:guava:33.0.0-jre")
                                }
                                """,
                        """
                                plugins {
                                    kotlin("jvm") version "2.0.21"
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation("com.google.guava:guava:33.0.0-jre")
                                }
                                """
                )
        );
    }

    /// The catalog entry names two spellings, and this is the other one: the Kotlin DSL `kotlin("stdlib")` helper,
    /// which Gradle expands to `org.jetbrains.kotlin:kotlin-stdlib`, so it is the same dependency as the coordinate
    /// form above.
    @Test
    void removesStdlibDeclaredWithKotlinShorthand() {
        rewriteRun(
                buildGradleKts(
                        """
                                plugins {
                                    kotlin("jvm") version "2.0.21"
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation(kotlin("stdlib"))
                                    implementation("com.google.guava:guava:33.0.0-jre")
                                }
                                """,
                        """
                                plugins {
                                    kotlin("jvm") version "2.0.21"
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation("com.google.guava:guava:33.0.0-jre")
                                }
                                """
                )
        );
    }

    @Nested
    class NoChange {

        /// The Kotlin plugin adds the standard library to `implementation` and nowhere else, so a declaration on a
        /// configuration of the project's own is not redundant â€” removing it would take the standard library off that
        /// configuration with nothing putting it back.
        @Test
        void noChangeToACustomConfiguration() {
            rewriteRun(
                    buildGradle(
                            """
                                    plugins {
                                        id 'org.jetbrains.kotlin.jvm' version '2.0.21'
                                    }

                                    repositories {
                                        mavenCentral()
                                    }

                                    configurations {
                                        tooling
                                    }

                                    dependencies {
                                        tooling 'org.jetbrains.kotlin:kotlin-stdlib:2.0.21'
                                    }
                                    """
                    )
            );
        }

        /// `api` is consumer-visible: the plugin's own contribution goes to `implementation`, so removing an `api`
        /// declaration would drop the standard library out of the published compile scope for everyone downstream.
        @Test
        void noChangeToAnApiDeclaration() {
            rewriteRun(
                    buildGradle(
                            """
                                    plugins {
                                        id 'org.jetbrains.kotlin.jvm' version '2.0.21'
                                        id 'java-library'
                                    }

                                    repositories {
                                        mavenCentral()
                                    }

                                    dependencies {
                                        api 'org.jetbrains.kotlin:kotlin-stdlib:2.0.21'
                                    }
                                    """
                    )
            );
        }

        /// The precondition is load-bearing: a project with no Kotlin plugin that depends on the standard library is using
        /// it as an ordinary library, and removing the declaration would stop it compiling. Before `FindPlugins` stopped
        /// treating an unset `pluginClass` as a match for every plugin, this case was removed too.
        @Test
        void noChangeWhenNoKotlinPluginApplied() {
            rewriteRun(
                    buildGradle(
                            """
                                    plugins {
                                        id 'java'
                                    }

                                    repositories {
                                        mavenCentral()
                                    }

                                    dependencies {
                                        implementation 'org.jetbrains.kotlin:kotlin-stdlib:2.0.21'
                                    }
                                    """
                    )
            );
        }

        @Test
        void keepsStdlibWhenDefaultDependencyIsDisabled() {
            rewriteRun(
                    // Without the plugin's default dependency this declaration is the only thing providing the stdlib
                    properties(
                            """
                                    kotlin.stdlib.default.dependency=false
                                    """,
                            spec -> spec.path("gradle.properties")
                    ),
                    buildGradle(
                            """
                                    plugins {
                                        id 'org.jetbrains.kotlin.jvm' version '2.0.21'
                                    }

                                    repositories {
                                        mavenCentral()
                                    }

                                    dependencies {
                                        implementation 'org.jetbrains.kotlin:kotlin-stdlib:2.0.21'
                                    }
                                    """
                    )
            );
        }

        @Test
        void keepsStdlibVersionNewerThanThePlugin() {
            rewriteRun(
                    // Removing it would quietly downgrade the standard library to the plugin's version
                    buildGradle(
                            """
                                    plugins {
                                        id 'org.jetbrains.kotlin.jvm' version '2.0.21'
                                    }

                                    repositories {
                                        mavenCentral()
                                    }

                                    dependencies {
                                        implementation 'org.jetbrains.kotlin:kotlin-stdlib:2.1.0'
                                    }
                                    """
                    )
            );
        }

        @Test
        void keepsStdlibWhenPluginPredatesTheDefaultDependency() {
            rewriteRun(
                    // The Kotlin plugin only began adding the standard library itself in 1.4
                    buildGradle(
                            """
                                    plugins {
                                        id 'org.jetbrains.kotlin.jvm' version '1.3.72'
                                    }

                                    repositories {
                                        mavenCentral()
                                    }

                                    dependencies {
                                        implementation 'org.jetbrains.kotlin:kotlin-stdlib:1.3.72'
                                    }
                                    """
                    )
            );
        }
    }
}
