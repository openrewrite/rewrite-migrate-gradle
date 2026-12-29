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
package org.openrewrite.gradle.migrate;

import org.junit.jupiter.api.Test;
import org.openrewrite.DocumentExample;
import org.openrewrite.Tree;
import org.openrewrite.marker.BuildTool;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.openrewrite.gradle.Assertions.buildGradle;
import static org.openrewrite.gradle.Assertions.buildGradleKts;
import static org.openrewrite.gradle.Assertions.settingsGradle;
import static org.openrewrite.gradle.Assertions.settingsGradleKts;
import static org.openrewrite.properties.Assertions.properties;

class GradleBestPracticesTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipeFromResources("org.openrewrite.gradle.migrate.GradleBestPractices")
          .allSources(source -> source.markers(GradleProjectMarkers.project()));
    }

    @DocumentExample
    @Test
    void groovyBuild() {
        rewriteRun(
          settingsGradle(
            """
              include 'app'
              """
          ),
          buildGradle(
            """
              plugins {
                  id 'java-library'
                  id 'java-library'
              }

              repositories {
                  mavenCentral()
              }

              dependencies {
                  api 'com.google.guava:guava:33.0.0-jre'
                  implementation 'org.slf4j:slf4j-api:' + slf4jVersion
                  testImplementation 'com.google.guava:guava:33.0.0-jre'
              }

              task hello {
                  doLast { println 'hello' }
              }
              """,
            """
              plugins {
                  id 'java-library'
              }

              repositories {
                  mavenCentral()
              }

              dependencies {
                  api 'com.google.guava:guava:33.0.0-jre'
                  implementation "org.slf4j:slf4j-api:$slf4jVersion"
                  testImplementation 'com.google.guava:guava:33.0.0-jre'
              }

              tasks.register("hello") {
                  doLast { println 'hello' }
              }
              """
          ),
          properties(
            """
              org.gradle.jvmargs=-Xmx2g
              """,
            """
              org.gradle.caching=true
              org.gradle.jvmargs=-Xmx2g -Dfile.encoding=UTF-8
              org.gradle.parallel=true
              org.gradle.tooling.parallel=true
              """,
            spec -> spec.path("gradle.properties")
          )
        );
    }

    @Test
    void kotlinBuild() {
        rewriteRun(
          settingsGradleKts(
            """
              rootProject.name = "example"
              """,
            """
              rootProject.name = "example"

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
                  `java-library`
                  `java-library`
              }

              repositories {
                  mavenCentral()
              }

              dependencies {
                  api("com.google.guava:guava:33.0.0-jre")
                  testImplementation("com.google.guava:guava:33.0.0-jre")
              }
              """,
            """
              plugins {
                  `java-library`
              }

              dependencies {
                  api("com.google.guava:guava:33.0.0-jre")
                  testImplementation("com.google.guava:guava:33.0.0-jre")
              }
              """
          ),
          properties(
            """
              org.gradle.jvmargs=-Xmx2g
              """,
            """
              org.gradle.caching=true
              org.gradle.jvmargs=-Xmx2g -Dfile.encoding=UTF-8
              org.gradle.parallel=true
              org.gradle.tooling.parallel=true
              """,
            spec -> spec.path("gradle.properties")
          )
        );
    }

    @Test
    void removesNonReproducibleArchiveSettingsOfABuildItMovesToGradle9() {
        rewriteRun(
          spec -> spec.allSources(source -> source.markers(
            GradleProjectMarkers.project(),
            new BuildTool(Tree.randomId(), BuildTool.Type.Gradle, "8.14.3"))),
          properties(
            """
              distributionBase=GRADLE_USER_HOME
              distributionPath=wrapper/dists
              distributionUrl=https\\://services.gradle.org/distributions/gradle-8.14.3-bin.zip
              zipStoreBase=GRADLE_USER_HOME
              zipStorePath=wrapper/dists
              """,
            spec -> spec.path("gradle/wrapper/gradle-wrapper.properties")
              .after(actual -> assertThat(actual).contains("gradle-9.").actual())
          ),
          properties(
            """
              org.gradle.caching=true
              org.gradle.jvmargs=-Dfile.encoding=UTF-8
              org.gradle.parallel=true
              org.gradle.tooling.parallel=true
              """,
            spec -> spec.path("gradle.properties")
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
              """,
            spec -> spec.afterRecipe(cu -> assertThat(cu.getMarkers().findFirst(BuildTool.class))
              .hasValueSatisfying(buildTool -> assertThat(buildTool.getVersion()).startsWith("9.")))
          )
        );
    }
}
