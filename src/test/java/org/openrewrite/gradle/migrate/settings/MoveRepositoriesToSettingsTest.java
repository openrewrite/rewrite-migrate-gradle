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
import org.openrewrite.Tree;
import org.openrewrite.gradle.marker.GradleProject;
import org.openrewrite.maven.tree.MavenRepository;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;
import org.openrewrite.test.SourceSpec;

import java.util.List;

import static org.openrewrite.gradle.Assertions.*;

class MoveRepositoriesToSettingsTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new MoveRepositoriesToSettings());
    }

    @DocumentExample("Declare the build's repositories once, in settings")
    @Test
    void movesRepositoriesFromBuildScript() {
        rewriteRun(
          settingsGradle(
            """
              rootProject.name = 'my-service'
              """,
            """
              rootProject.name = 'my-service'

              dependencyResolutionManagement {
                  repositories {
                      mavenCentral()
                  }
              }
              """
          ),
          buildGradle(
            """
              plugins {
                  id 'java'
              }

              repositories {
                  mavenCentral()
              }

              dependencies {
                  implementation 'com.google.guava:guava:33.0.0-jre'
              }
              """,
            """
              plugins {
                  id 'java'
              }

              dependencies {
                  implementation 'com.google.guava:guava:33.0.0-jre'
              }
              """
          )
        );
    }

    @Test
    void movesRepositoriesInKotlinDsl() {
        rewriteRun(
          settingsGradleKts(
            """
              rootProject.name = "my-service"
              """,
            """
              rootProject.name = "my-service"

              dependencyResolutionManagement {
                  repositories {
                      mavenCentral()
                  }
              }
              """
          ),
          buildGradleKts(
            """
              plugins {
                  id("java")
              }

              repositories {
                  mavenCentral()
              }
              """,
            """
              plugins {
                  id("java")
              }
              """
          )
        );
    }

    /// The moved block keeps the indentation the build file gave it, rather than gaining a second one around it.
    @Test
    void keepsTheIndentationOfTheMovedBlock() {
        rewriteRun(
          settingsGradleKts(
            """
              rootProject.name = "my-service"
              """,
            """
              rootProject.name = "my-service"

              dependencyResolutionManagement {
                repositories {
                  mavenCentral()
                }
              }
              """
          ),
          buildGradleKts(
            """
              plugins {
                id("java")
              }

              repositories {
                mavenCentral()
              }
              """,
            """
              plugins {
                id("java")
              }
              """
          )
        );
    }

    /// An empty settings file has no last line to copy, so the one written ends with a newline.
    @Test
    void endsAnEmptySettingsFileWithANewline() {
        rewriteRun(
          settingsGradleKts(
            "",
            """
              dependencyResolutionManagement {
                  repositories {
                      mavenCentral()
                  }
              }
              """,
            SourceSpec::noTrim
          ),
          buildGradleKts(
            """
              repositories {
                  mavenCentral()
              }
              """,
            ""
          )
        );
    }

    @Test
    void ignoresBlockCommentsWhenReadingTheIndentation() {
        rewriteRun(
          settingsGradleKts(
            """
              rootProject.name = "my-service"
              """,
            """
              rootProject.name = "my-service"

              dependencyResolutionManagement {
                  repositories {
                  /*
                   * Only released artifacts
                   */
                      mavenCentral()
                  }
              }
              """
          ),
          buildGradleKts(
            """
              repositories {
              /*
               * Only released artifacts
               */
                  mavenCentral()
              }
              """,
            ""
          )
        );
    }

    @Nested
    class NoChange {

        @Test
        void buildWithoutSettingsFile() {
            rewriteRun(
              buildGradle(
                """
                  repositories {
                      mavenCentral()
                  }
                  """
              )
            );
        }

        @Test
        void pluginRepositoryBesideFlatDir() {
            rewriteRun(
              settingsGradle(
                """
                  rootProject.name = 'my-service'
                  """
              ),
              buildGradle(
                """
                  repositories {
                      mavenCentral()
                      flatDir {
                          dirs 'libs'
                      }
                  }
                  """,
                spec -> spec.markers(project(
                  MavenRepository.MAVEN_CENTRAL,
                  new MavenRepository("addedByPlugin", "https://repo.example.com/maven", "true", "true", true, null, null, null, null)))
              )
            );
        }

        @Test
        void twoRepositoriesBlocks() {
            rewriteRun(
              settingsGradle(
                """
                  rootProject.name = 'my-service'
                  """
              ),
              buildGradle(
                """
                  repositories {
                      mavenCentral()
                  }

                  repositories {
                      mavenLocal()
                  }
                  """
              )
            );
        }

        /// With more than one project the repositories of each are not interchangeable: hoisting one project's into
        /// settings applies it to all of them, which can change which repository a coordinate resolves from.
        @Test
        void noChangeInAMultiProjectBuild() {
            rewriteRun(
              settingsGradle(
                """
                  rootProject.name = 'my-service'
                  include(':library')
                  """
              ),
              buildGradle(
                """
                  repositories {
                      mavenCentral()
                  }
                  """
              )
            );
        }

        @Test
        void noChangeWhenSettingsAlreadyManagesResolution() {
            rewriteRun(
              settingsGradle(
                """
                  dependencyResolutionManagement {
                      repositories {
                          mavenCentral()
                      }
                  }
                  """
              ),
              buildGradle(
                """
                  repositories {
                      gradlePluginPortal()
                  }
                  """
              )
            );
        }

        /// A `buildscript` block's repositories resolve the build's own classpath, not the project's dependencies, and
        /// `dependencyResolutionManagement` does not serve them.
        @Test
        void noChangeToBuildscriptRepositories() {
            rewriteRun(
              settingsGradle(
                """
                  rootProject.name = 'my-service'
                  """
              ),
              buildGradle(
                """
                  buildscript {
                      repositories {
                          mavenCentral()
                      }
                  }
                  """
              )
            );
        }

        /// Repositories inside `publishing` are where artifacts go, not where dependencies come from.
        @Test
        void noChangeToPublishingRepositories() {
            rewriteRun(
              settingsGradle(
                """
                  rootProject.name = 'my-service'
                  """
              ),
              buildGradle(
                """
                  plugins {
                      id 'maven-publish'
                  }

                  publishing {
                      repositories {
                          maven {
                              url = 'https://example.com/repo'
                          }
                      }
                  }
                  """
              )
            );
        }

        /// A `repositories` block inside `allprojects` is multi-project configuration by nature, even when the build
        /// happens to have one project today.
        @Test
        void noChangeToAllprojectsRepositories() {
            rewriteRun(
              settingsGradle(
                """
                  rootProject.name = 'my-service'
                  """
              ),
              buildGradle(
                """
                  allprojects {
                      repositories {
                          mavenCentral()
                      }
                  }
                  """
              )
            );
        }

        /// A plugin can add repositories to the project, as `org.openrewrite.build.recipe-library` adds CGP and Maven
        /// Central. Gradle then uses the project's repositories and ignores those in settings, so the moved ones would
        /// silently stop being used. The `GradleProject` marker lists more repositories than the block declares.
        @Test
        void noChangeWhenPluginsAddRepositories() {
            rewriteRun(
              settingsGradleKts(
                """
                  rootProject.name = "rewrite-third-party"
                  """
              ),
              buildGradleKts(
                """
                  plugins {
                      id("org.openrewrite.build.recipe-library") version "latest.release"
                  }

                  repositories {
                      maven {
                          name = "centralOpenRewrite"
                          url = uri("https://repo.maven.apache.org/maven2")
                      }
                  }
                  """,
                spec -> spec.markers(project(
                  new MavenRepository("cgp", "https://artifacts.codegenomeproject.org/maven", "true", "true", true, null, null, null, null),
                  MavenRepository.MAVEN_CENTRAL,
                  new MavenRepository("centralOpenRewrite", "https://repo.maven.apache.org/maven2", "true", "true", true, null, null, null, null)))
              )
            );
        }
    }

    @Test
    void movesRepositoriesTheMarkerAgreesWith() {
        rewriteRun(
          settingsGradle(
            """
              rootProject.name = 'my-service'
              """,
            """
              rootProject.name = 'my-service'

              dependencyResolutionManagement {
                  repositories {
                      mavenCentral()
                  }
              }
              """
          ),
          buildGradle(
            """
              repositories {
                  mavenCentral()
              }
              """,
            """
              """,
            spec -> spec.markers(project(MavenRepository.MAVEN_CENTRAL))
          )
        );
    }

    private static GradleProject project(MavenRepository... repositories) {
        return GradleProject.builder()
          .id(Tree.randomId())
          .mavenRepositories(List.of(repositories))
          .build();
    }
}
