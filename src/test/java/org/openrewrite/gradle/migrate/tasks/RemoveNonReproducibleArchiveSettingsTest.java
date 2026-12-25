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

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.openrewrite.DocumentExample;
import org.openrewrite.ExecutionContext;
import org.openrewrite.SourceFile;
import org.openrewrite.Tree;
import org.openrewrite.TreeVisitor;
import org.openrewrite.marker.BuildTool;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static java.util.Objects.requireNonNull;
import static org.openrewrite.gradle.Assertions.buildGradle;
import static org.openrewrite.gradle.Assertions.buildGradleKts;
import static org.openrewrite.properties.Assertions.properties;
import static org.openrewrite.test.RewriteTest.toRecipe;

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

        @Test
        void keepsOverridesOfAGradle9Build() {
            // On Gradle 9 archives are reproducible by default, so an override there is a choice made against that default
            rewriteRun(
              spec -> spec.allSources(source -> source.markers(new BuildTool(Tree.randomId(), BuildTool.Type.Gradle, "9.9.1"))),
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

        @Test
        void keepsOverridesWhenTheWrapperIsOnGradle9() {
            rewriteRun(
              properties(
                "distributionUrl=https\\://services.gradle.org/distributions/gradle-9.9.1-bin.zip",
                spec -> spec.path("gradle/wrapper/gradle-wrapper.properties")
              ),
              buildGradleKts(
                """
                  tasks.jar {
                      isPreserveFileTimestamps = true
                      isReproducibleFileOrder = false
                  }
                  """
              )
            );
        }

        @Test
        void nestedBuildFollowsItsOwnWrapper() {
            rewriteRun(
              properties(
                "distributionUrl=https\\://services.gradle.org/distributions/gradle-8.14.3-bin.zip",
                spec -> spec.path("gradle/wrapper/gradle-wrapper.properties")
              ),
              properties(
                "distributionUrl=https\\://services.gradle.org/distributions/gradle-9.9.1-bin.zip",
                spec -> spec.path("tools/gradle/wrapper/gradle-wrapper.properties")
              ),
              buildGradleKts(
                """
                  tasks.jar {
                      isPreserveFileTimestamps = true
                  }
                  """,
                spec -> spec.path("tools/build.gradle.kts")
              )
            );
        }
    }

    @Test
    void removesOverridesWhenTheSameRunMovesTheBuildToGradle9() {
        rewriteRun(
          spec -> spec
            .recipes(
              toRecipe(() -> new TreeVisitor<>() {
                  @Override
                  public Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                      SourceFile sourceFile = (SourceFile) requireNonNull(tree);
                      return sourceFile.withMarkers(sourceFile.getMarkers().computeByType(
                        new BuildTool(Tree.randomId(), BuildTool.Type.Gradle, "9.9.1"),
                        (existing, updated) -> existing.withVersion("9.9.1")));
                  }
              }),
              new RemoveNonReproducibleArchiveSettings())
            .allSources(source -> source.markers(new BuildTool(Tree.randomId(), BuildTool.Type.Gradle, "8.14.3"))),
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

    @Test
    void removesOverridesWhenTheWrapperIsOnGradle8() {
        rewriteRun(
          properties(
            "distributionUrl=https\\://services.gradle.org/distributions/gradle-8.14.3-bin.zip",
            spec -> spec.path("gradle/wrapper/gradle-wrapper.properties")
          ),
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
