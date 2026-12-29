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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openrewrite.DocumentExample;
import org.openrewrite.gradle.ChangeDependencyGroupId;
import org.openrewrite.gradle.migrate.GradleProjectMarkers;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.gradle.Assertions.buildGradle;
import static org.openrewrite.gradle.Assertions.buildGradleKts;

class DependencyUseStringInterpolationTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new DependencyUseStringInterpolation())
          .allSources(source -> source.markers(GradleProjectMarkers.project()));
    }

    @DocumentExample
    @Test
    void concatenatedVersion() {
        rewriteRun(
          buildGradle(
            """
              plugins {
                  id 'java-library'
              }

              def guavaVersion = '33.0.0-jre'
              dependencies {
                  api 'com.google.guava:guava:' + guavaVersion
                  implementation('org.slf4j:slf4j-api:' + versions.slf4j)
              }
              """,
            """
              plugins {
                  id 'java-library'
              }

              def guavaVersion = '33.0.0-jre'
              dependencies {
                  api "com.google.guava:guava:$guavaVersion"
                  implementation("org.slf4j:slf4j-api:${versions.slf4j}")
              }
              """
          )
        );
    }

    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
      "implementation 'g:a:' + v                            | implementation \"g:a:$v\"",
      "implementation \"g:a:\" + v                          | implementation \"g:a:$v\"",
      "implementation('g:a:' + v)                           | implementation(\"g:a:$v\")",
      "implementation( 'g:a:' + v )                         | implementation( \"g:a:$v\" )",
      "implementation 'g:a:'+v                              | implementation \"g:a:$v\"",
      "implementation 'g:a:' + rootProject.ext.v            | implementation \"g:a:${rootProject.ext.v}\"",
      "implementation 'g:a:' + v$1                          | implementation \"g:a:${v$1}\"",
      "implementation('g:a:' + v) { transitive = false }    | implementation(\"g:a:$v\") { transitive = false }",
      "implementation 'g:a:' + v, 'g:b:' + v                | implementation \"g:a:$v\", \"g:b:$v\"",
      "implementation 'g:a:1.0', 'g:b:' + v                 | implementation 'g:a:1.0', \"g:b:$v\"",
      "customConfiguration 'g:a:' + v                       | customConfiguration \"g:a:$v\"",
      "if (legacy) implementation 'g:a:' + v                | if (legacy) implementation \"g:a:$v\"",
      "implementation platform('g:a:' + v)                  | implementation platform(\"g:a:$v\")",
      "implementation(enforcedPlatform('g:a:' + v))         | implementation(enforcedPlatform(\"g:a:$v\"))"
    })
    @ParameterizedTest
    void groovy(String before, String after) {
        rewriteRun(
          buildGradle(inDependencies(before), inDependencies(after))
        );
    }

    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
      "implementation(\"g:a:\" + v)                          | implementation(\"g:a:$v\")",
      "implementation(\"g:a:\" + v) { isTransitive = false } | implementation(\"g:a:$v\") { isTransitive = false }",
      "implementation( \"g:a:\" + v )                        | implementation( \"g:a:$v\" )",
      "if (legacy) implementation(\"g:a:\" + v)              | if (legacy) implementation(\"g:a:$v\")",
      "implementation(platform(\"g:a:\" + v))                | implementation(platform(\"g:a:$v\"))"
    })
    @ParameterizedTest
    void kotlin(String before, String after) {
        rewriteRun(
          buildGradleKts(inDependencies(before), inDependencies(after))
        );
    }

    @Test
    void severalNotationsOnTheirOwnLines() {
        rewriteRun(
          buildGradle(
            """
              dependencies {
                  implementation(
                      'g:a:' + v, // the first
                      'g:b:' + v
                  )
              }
              """,
            """
              dependencies {
                  implementation(
                      "g:a:$v", // the first
                      "g:b:$v"
                  )
              }
              """
          )
        );
    }

    @Test
    void buildscriptClasspath() {
        rewriteRun(
          buildGradle(
            """
              buildscript {
                  dependencies {
                      classpath 'g:a:' + v
                  }
              }
              """,
            """
              buildscript {
                  dependencies {
                      classpath "g:a:$v"
                  }
              }
              """
          )
        );
    }

    @Test
    void laterRecipesChangeTheInterpolatedNotation() {
        rewriteRun(
          spec -> spec.recipes(
            new DependencyUseStringInterpolation(),
            new ChangeDependencyGroupId("g", "a", "h", null)
          ),
          buildGradle(
            """
              dependencies {
                  implementation 'g:a:' + v
              }
              """,
            """
              dependencies {
                  implementation "h:a:$v"
              }
              """
          )
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {
      "implementation \"g:a:$v\"",
      "implementation 'g:a:1.0'",
      "implementation 'g:a:' + '1.0'",
      "implementation prefix + v",
      "implementation 'prefix-' + v",
      "implementation 'g:a:' + version('a')",
      "implementation 'g:a:' + versions['a']",
      "implementation 'g:a:' + versions?.a",
      "implementation 'g:a:' + libs.versions.a.get()",
      "implementation 'g:a:' + v + ':sources'",
      "implementation 'g:a:' + v + '!!'",
      "implementation 'g:a:' + major + '.' + minor",
      "implementation 'g:a:' + '1.' + minor",
      "implementation 'g:a:1.' + minor",
      "implementation 'g:a_' + scala + ':1.0'",
      "implementation 'g:a_' + scala + ':' + v",
      "implementation 'g:' + a",
      "implementation 'g:a:' + (release ? v : w)",
      "implementation 'g:a:' + 1",
      "implementation \"g:a:$major\" + minor",
      "implementation 'g:a:\\$' + v",
      "implementation 'g:a:$' + v",
      "implementation 'g:a:\\t' + v",
      "implementation 'g:a:\"' + v",
      "implementation '''g:a:''' + v",
      "implementation \"\"\"g:a:\"\"\" + v",
      "implementation 'g:a:' /* why */ + v",
      "implementation 'g:a:' + /* why */ v",
      "implementation 'g:a:' +\n        v",
      "implementation group: 'g', name: 'a', version: '1.' + v",
      "implementation project(':a:b' + v)",
      "implementation files('g:a:' + v)",
      "implementation lib('g:a:' + v)",
      "implementation('g:a:1.0') { because 'g:a:' + v }",
      "def notation = 'g:a:' + v",
      "def notation = lib('g:a:' + v)",
      "println 'g:a:' + v",
      "logger.info('g:a:' + v)",
      "notations.add('g:a:' + v)",
      "constraints { implementation 'g:a:' + v }"
    })
    void unchangedInGroovy(String statement) {
        rewriteRun(
          buildGradle(inDependencies(statement))
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {
      "implementation(\"g:a:\" + version(\"a\"))",
      "implementation(\"g:a:\" + versions.a)",
      "implementation(\"g:a:\" + libs.versions.a.get())",
      "implementation(\"g:a:\" + v + \":sources\")",
      "implementation(\"g:a:\" + v!!)",
      "implementation(\"g:a:\" + if (latest) \"2.+\" else \"2.6\")",
      "implementation(\"g:a:\\$\" + v)",
      "implementation(\"\"\"g:a:\"\"\" + v)",
      "implementation(\"g:a:\" + /* why */ v)",
      "val notation = \"g:a:\" + v"
    })
    void unchangedInKotlin(String statement) {
        rewriteRun(
          buildGradleKts(inDependencies(statement))
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {
      "def shade(notation) { shaded.add(notation) }",
      "void shade(Object notation) { shaded.add(notation) }",
      "ext.shade = { notation -> shaded.add(notation) }",
      "ext {\n    shade = { notation -> shaded.add(notation) }\n}"
    })
    void unchangedInCallToHelperOfTheScript(String helper) {
        rewriteRun(
          buildGradle(helper + "\n" + inDependencies("shade 'g:a:' + v"))
        );
    }

    @Test
    void unchangedOutsideDependencies() {
        rewriteRun(
          buildGradle(
            """
              def notation = 'g:a:' + v
              ext.libraries = [
                  a: 'g:a:' + v
              ]
              println 'g:a:' + v
              configurations.all {
                  resolutionStrategy.force 'g:a:' + v
              }
              """
          )
        );
    }

    private static String inDependencies(String statement) {
        return "dependencies {\n    " + statement + "\n}\n";
    }
}
