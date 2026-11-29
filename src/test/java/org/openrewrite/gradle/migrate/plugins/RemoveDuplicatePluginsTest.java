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
    void groovyCorePluginDeclaredTwice() {
        rewriteRun(
          buildGradle(
            """
              plugins {
                  id 'java'
                  id 'java'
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

    /// Gradle accepts `apply plugin` twice, the second is a no-op, so it is not a declaration this recipe removes.
    /// `UsePluginsBlock` turns these into a `plugins` block, after which this recipe removes the duplicate.
    @Test
    void doNotChangeApplyPluginStatements() {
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

    /// Removing one of two different versions changes which version is applied; that is the author's decision.
    @Test
    void doNotChangeWhenVersionsDiffer() {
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
    void doNotChangeInterpolatedVersions() {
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

    @Test
    void doNotChangeWhenApplyFlagDiffers() {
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
    void unchangedWhenNoDuplicates() {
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

    /// Only the `plugins` block is a declaration; the same call elsewhere is not one.
    @Test
    void doNotChangeOutsideThePluginsBlock() {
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
