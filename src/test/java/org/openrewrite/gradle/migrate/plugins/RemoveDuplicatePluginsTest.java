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
package org.openrewrite.gradle.migrate.plugins;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.openrewrite.DocumentExample;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.gradle.Assertions.buildGradle;
import static org.openrewrite.gradle.Assertions.buildGradleKts;

class RemoveDuplicatePluginsTest implements RewriteTest {
    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new RemoveDuplicatePlugins());
    }

    @DocumentExample
    @Test
    void groovyDsl() {
        rewriteRun(
                buildGradle(
                        """
                                plugins {
                                    id 'java-library'
                                    id 'org.springframework.boot' version '3.2.0'
                                    id 'java-library'
                                    id 'org.springframework.boot' version '3.2.0'
                                }
                                """,
                        """
                                plugins {
                                    id 'java-library'
                                    id 'org.springframework.boot' version '3.2.0'
                                }
                                """
                )
        );
    }

    @Test
    void kotlinDsl() {
        rewriteRun(
                buildGradleKts(
                        """
                                plugins {
                                    id("java-library")
                                    id("org.springframework.boot") version "3.2.0"
                                    id("java-library")
                                    id("org.springframework.boot") version "3.2.0"
                                }
                                """,
                        """
                                plugins {
                                    id("java-library")
                                    id("org.springframework.boot") version "3.2.0"
                                }
                                """
                )
        );
    }

    @Test
    void kotlinAccessorDeclaredTwice() {
        rewriteRun(
                buildGradleKts(
                        """
                                plugins {
                                    java
                                    java
                                }
                                """,
                        """
                                plugins {
                                    java
                                }
                                """
                )
        );
    }

    @Test
    void kotlinIdAndAccessorFormsAreTheSameDeclaration() {
        rewriteRun(
                buildGradleKts(
                        """
                                plugins {
                                    java
                                    id("java")
                                }
                                """,
                        """
                                plugins {
                                    java
                                }
                                """
                )
        );
    }

    @Test
    void differentQuotingAndParenthesesAreTheSameDeclaration() {
        rewriteRun(
                buildGradle(
                        """
                                plugins {
                                    id 'java-library'
                                    id("java-library")
                                    id "java-library"
                                }
                                """,
                        """
                                plugins {
                                    id 'java-library'
                                }
                                """
                )
        );
    }

    @Test
    void kotlinShorthandAndFullIdAreTheSameDeclaration() {
        rewriteRun(
                buildGradleKts(
                        """
                                plugins {
                                    kotlin("jvm") version "2.1.0"
                                    id("org.jetbrains.kotlin.jvm") version "2.1.0"
                                }
                                """,
                        """
                                plugins {
                                    kotlin("jvm") version "2.1.0"
                                }
                                """
                )
        );
    }

    @Test
    void applyFalseWithoutVersionDeclaredTwice() {
        rewriteRun(
                buildGradle(
                        """
                                plugins {
                                    id 'java-library'
                                    id 'org.springframework.boot' apply false
                                    id 'org.springframework.boot' apply false
                                }
                                """,
                        """
                                plugins {
                                    id 'java-library'
                                    id 'org.springframework.boot' apply false
                                }
                                """
                )
        );
    }

    @Nested
    class NoChange {
        @Test
        void applyPluginStatements() {
            rewriteRun(
                    buildGradle(
                            """
                                    apply plugin: 'java'
                                    apply plugin: 'java'
                                    """
                    )
            );
        }

        @Test
        void versionsDiffer() {
            rewriteRun(
                    buildGradle(
                            """
                                    plugins {
                                        id 'org.springframework.boot' version '3.2.0'
                                        id 'org.springframework.boot' version '3.1.0'
                                    }
                                    """
                    )
            );
        }

        @Test
        void interpolatedVersions() {
            rewriteRun(
                    buildGradle(
                            """
                                    plugins {
                                        id 'org.springframework.boot' version "${bootVersion}"
                                        id 'org.springframework.boot' version "${otherBootVersion}"
                                    }
                                    """
                    )
            );
        }

        @Test
        void applyFlagDiffers() {
            rewriteRun(
                    buildGradle(
                            """
                                    plugins {
                                        id 'java-library'
                                        id 'java-library' apply false
                                    }
                                    """
                    )
            );
        }

        @Test
        void noDuplicates() {
            rewriteRun(
                    buildGradleKts(
                            """
                                    plugins {
                                        id("java-library")
                                        id("maven-publish")
                                    }
                                    """
                    )
            );
        }

        @Test
        void outsideThePluginsBlock() {
            rewriteRun(
                    buildGradle(
                            """
                                    dependencies {
                                        implementation 'com.google.guava:guava:33.0.0-jre'
                                        implementation 'com.google.guava:guava:33.0.0-jre'
                                    }
                                    """
                    )
            );
        }
    }
}
