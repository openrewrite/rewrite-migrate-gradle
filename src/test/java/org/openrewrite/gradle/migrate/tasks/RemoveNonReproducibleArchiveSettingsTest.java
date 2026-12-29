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
package org.openrewrite.gradle.migrate.tasks;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openrewrite.DocumentExample;
import org.openrewrite.Tree;
import org.openrewrite.marker.BuildTool;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.gradle.Assertions.buildGradle;
import static org.openrewrite.gradle.Assertions.buildGradleKts;

class RemoveNonReproducibleArchiveSettingsTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new RemoveNonReproducibleArchiveSettings());
    }

    @DocumentExample("Let archives take Gradle's reproducible defaults")
    @Test
    void removesBothOverrides() {
        rewriteRun(
          buildGradle(
            """
              tasks.withType(Jar) {
                  preserveFileTimestamps = true
                  reproducibleFileOrder = false
                  archiveBaseName = 'app'
              }
              """,
            """
              tasks.withType(Jar) {
                  archiveBaseName = 'app'
              }
              """
          )
        );
    }

    @Test
    void removesKotlinDslOverrides() {
        rewriteRun(
          buildGradleKts(
            """
              tasks.jar {
                  isPreserveFileTimestamps = true
                  isReproducibleFileOrder = false
              }
              """,
            // Emptied, it would only realise the task eagerly
            ""
          )
        );
    }

    @Test
    void removesConfigurationBlockLeftEmpty() {
        rewriteRun(
          buildGradle(
            """
              plugins {
                  id 'java'
              }

              tasks.withType(AbstractArchiveTask).configureEach {
                  preserveFileTimestamps = true
                  reproducibleFileOrder = false
              }
              """,
            """
              plugins {
                  id 'java'
              }
              """
          )
        );
    }

    @Test
    void keepsTaskRegistrationLeftEmpty() {
        rewriteRun(
          buildGradle(
            """
              tasks.register('bundle', Zip) {
                  preserveFileTimestamps = true
              }
              """,
            // The registration stays - removing it would remove the task - but its closure is optional
            """
              tasks.register('bundle', Zip)
              """
          )
        );
    }

    @Nested
    class NoChange {

        /// Only the override that defeats reproducibility is removed; a value written explicitly to agree with the
        /// default is left alone.
        @Test
        void noChangeWhenAlreadySetReproducibly() {
            rewriteRun(
              buildGradle(
                """
                  tasks.withType(Jar) {
                      preserveFileTimestamps = false
                      reproducibleFileOrder = true
                  }
                  """
              )
            );
        }

        @Test
        void noChangeToUnrelatedAssignments() {
            rewriteRun(
              buildGradle(
                """
                  tasks.withType(Jar) {
                      archiveBaseName = 'app'
                      duplicatesStrategy = 'exclude'
                  }
                  """
              )
            );
        }

        @Test
        void doNotRemoveBlockThatWasAlreadyEmpty() {
            rewriteRun(
              buildGradle(
                """
                  tasks.withType(AbstractArchiveTask).configureEach {
                  }
                  """
              )
            );
        }

        @ParameterizedTest
        @ValueSource(strings = {"9.0", "9.0.0", "9.9.1", "10.0.0"})
        void keepsOverridesOfAGradle9Build(String version) {
            // On Gradle 9 archives are reproducible by default, so an override there is a choice made against that default
            rewriteRun(
              spec -> spec.allSources(source -> source.markers(new BuildTool(Tree.randomId(), BuildTool.Type.Gradle, version))),
              buildGradleKts(
                """
                  fun AbstractArchiveTask.keepModesAndTimes() {
                      useFileSystemPermissions()
                      isPreserveFileTimestamps = true
                  }

                  tasks.named<Zip>("distZip") {
                      isPreserveFileTimestamps = true
                  }
                  """
              )
            );
        }
    }

    @Test
    void removesOverridesOfAGradle8Build() {
        rewriteRun(
          spec -> spec.allSources(source -> source.markers(new BuildTool(Tree.randomId(), BuildTool.Type.Gradle, "8.14.3"))),
          buildGradleKts(
            """
              tasks.jar {
                  isPreserveFileTimestamps = true
                  archiveBaseName = "app"
              }
              """,
            """
              tasks.jar {
                  archiveBaseName = "app"
              }
              """
          )
        );
    }
}
