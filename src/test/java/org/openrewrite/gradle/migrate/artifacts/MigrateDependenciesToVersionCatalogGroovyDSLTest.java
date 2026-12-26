/*
 * Copyright 2025 the original author or authors.
 * <p>
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 * <p>
 * https://www.apache.org/licenses/LICENSE-2.0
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
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.gradle.Assertions.buildGradle;
import static org.openrewrite.gradle.Assertions.settingsGradle;
import static org.openrewrite.gradle.toolingapi.Assertions.withToolingApi;
import static org.openrewrite.java.Assertions.java;
import static org.openrewrite.properties.Assertions.properties;
import static org.openrewrite.toml.Assertions.toml;

class MigrateDependenciesToVersionCatalogGroovyDSLTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.beforeRecipe(withToolingApi())
                .recipe(new MigrateDependenciesToVersionCatalog());
    }

    @DocumentExample
    @Test
    void migrateStringNotationDependencies() {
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
                                    implementation 'org.springframework:spring-core:5.3.0'
                                    testImplementation 'junit:junit:4.13.2'
                                    runtimeOnly 'com.h2database:h2:1.4.200'
                                }
                                """,
                        """
                                plugins {
                                    id 'java'
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation libs.spring.core
                                    testImplementation libs.junit
                                    runtimeOnly libs.h2
                                }
                                """
                ),
                toml(
                        doesNotExist(),
                        """
                                [versions]
                                spring-core = "5.3.0"
                                junit = "4.13.2"
                                h2 = "1.4.200"

                                [libraries]
                                spring-core = { group = "org.springframework", name = "spring-core", version.ref = "spring-core" }
                                junit = { group = "junit", name = "junit", version.ref = "junit" }
                                h2 = { group = "com.h2database", name = "h2", version.ref = "h2" }
                                """,
                        spec -> spec.path("gradle/libs.versions.toml")
                )
        );
    }

    @Test
    void migrateMapNotationDependencies() {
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
                                    implementation group: 'org.apache.commons', name: 'commons-lang3', version: '3.12.0'
                                    testImplementation group: 'org.mockito', name: 'mockito-core', version: '4.6.1'
                                }
                                """,
                        """
                                plugins {
                                    id 'java'
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation libs.commons.lang3
                                    testImplementation libs.mockito.core
                                }
                                """
                ),
                toml(
                        doesNotExist(),
                        """
                                [versions]
                                commons-lang3 = "3.12.0"
                                mockito-core = "4.6.1"

                                [libraries]
                                commons-lang3 = { group = "org.apache.commons", name = "commons-lang3", version.ref = "commons-lang3" }
                                mockito-core = { group = "org.mockito", name = "mockito-core", version.ref = "mockito-core" }
                                """,
                        spec -> spec.path("gradle/libs.versions.toml")
                )
        );
    }

    @Test
    void doNotMigrateProjectDependencies() {
        rewriteRun(
                settingsGradle(
                        """
                                rootProject.name = 'test'
                                include 'core'
                                include 'test-utils'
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
                                    implementation project(':core')
                                    implementation 'org.springframework:spring-core:5.3.0'
                                    testImplementation project(':test-utils')
                                }
                                """,
                        """
                                plugins {
                                    id 'java'
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation project(':core')
                                    implementation libs.spring.core
                                    testImplementation project(':test-utils')
                                }
                                """,
                        spec -> spec.path("build.gradle")
                ),
                buildGradle(
                        """
                                plugins {
                                    id 'java'
                                }
                                """,
                        spec -> spec.path("core/build.gradle")
                ),
                buildGradle(
                        """
                                plugins {
                                    id 'java'
                                }
                                """,
                        spec -> spec.path("test-utils/build.gradle")
                ),
                toml(
                        doesNotExist(),
                        """
                                [versions]
                                spring-core = "5.3.0"

                                [libraries]
                                spring-core = { group = "org.springframework", name = "spring-core", version.ref = "spring-core" }
                                """,
                        spec -> spec.path("gradle/libs.versions.toml")
                )
        );
    }

    @Test
    void handleMixedNotations() {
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
                                    implementation 'org.springframework:spring-core:5.3.0'
                                    implementation group: 'org.springframework', name: 'spring-context', version: '5.3.0'
                                    implementation('org.springframework:spring-web:5.3.0') {
                                        exclude group: 'commons-logging'
                                    }
                                }
                                """,
                        """
                                plugins {
                                    id 'java'
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation libs.spring.core
                                    implementation libs.spring.context
                                    implementation(libs.spring.web) {
                                        exclude group: 'commons-logging'
                                    }
                                }
                                """
                ),
                toml(
                        doesNotExist(),
                        """
                                [versions]
                                spring-core = "5.3.0"
                                spring-context = "5.3.0"
                                spring-web = "5.3.0"

                                [libraries]
                                spring-core = { group = "org.springframework", name = "spring-core", version.ref = "spring-core" }
                                spring-context = { group = "org.springframework", name = "spring-context", version.ref = "spring-context" }
                                spring-web = { group = "org.springframework", name = "spring-web", version.ref = "spring-web" }
                                """,
                        spec -> spec.path("gradle/libs.versions.toml")
                )
        );
    }

    @Test
    void migrateDependenciesWithVersionsFromGradleProperties() {
        rewriteRun(
                properties(
                        """
                                junitVersion=4.13.2
                                mockitoVersion=4.6.1
                                commonsLangVersion=3.12.0
                                unrelatedProperty=someValue
                                """,
                        """
                                unrelatedProperty=someValue
                                """,
                        spec -> spec.path("gradle.properties")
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
                                    testImplementation "junit:junit:$junitVersion"
                                    implementation "org.apache.commons:commons-lang3:${commonsLangVersion}"
                                    testImplementation group: 'org.mockito', name: 'mockito-core', version: mockitoVersion
                                }
                                """,
                        """
                                plugins {
                                    id 'java'
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    testImplementation libs.junit
                                    implementation libs.commons.lang3
                                    testImplementation libs.mockito.core
                                }
                                """
                ),
                toml(
                        doesNotExist(),
                        """
                                [versions]
                                junit = "4.13.2"
                                commons-lang3 = "3.12.0"
                                mockito-core = "4.6.1"

                                [libraries]
                                junit = { group = "junit", name = "junit", version.ref = "junit" }
                                commons-lang3 = { group = "org.apache.commons", name = "commons-lang3", version.ref = "commons-lang3" }
                                mockito-core = { group = "org.mockito", name = "mockito-core", version.ref = "mockito-core" }
                                """,
                        spec -> spec.path("gradle/libs.versions.toml")
                )
        );
    }

    @Test
    void referenceOnlyLibrariesOfExistingCatalog() {
        rewriteRun(
                toml(
                        """
                                [versions]
                                guava-version = "31.0-jre"

                                [libraries]
                                guava = { group = "com.google.guava", name = "guava", version.ref = "guava-version" }
                                """,
                        spec -> spec.path("gradle/libs.versions.toml")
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
                                    implementation 'com.google.guava:guava:31.0-jre'
                                    implementation 'org.springframework:spring-core:5.3.0'
                                    testImplementation 'junit:junit:4.13.2'
                                }
                                """,
                        """
                                plugins {
                                    id 'java'
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation libs.guava
                                    implementation 'org.springframework:spring-core:5.3.0'
                                    testImplementation 'junit:junit:4.13.2'
                                }
                                """
                )
        );
    }

    @Test
    void referenceMultiSegmentAliasesWithNestedAccessors() {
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
                                    implementation 'org.apache.logging.log4j:log4j-1.2-api:2.20.0'
                                    testImplementation 'org.junit.jupiter:junit-jupiter-api:5.10.0'
                                }
                                """,
                        """
                                plugins {
                                    id 'java'
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation libs.log4j12.api
                                    testImplementation libs.junit.jupiter.api
                                }
                                """,
                        spec -> spec.path("build.gradle")
                ),
                toml(
                        doesNotExist(),
                        """
                                [versions]
                                log4j12-api = "2.20.0"
                                junit-jupiter-api = "5.10.0"

                                [libraries]
                                log4j12-api = { group = "org.apache.logging.log4j", name = "log4j-1.2-api", version.ref = "log4j12-api" }
                                junit-jupiter-api = { group = "org.junit.jupiter", name = "junit-jupiter-api", version.ref = "junit-jupiter-api" }
                                """,
                        spec -> spec.path("gradle/libs.versions.toml")
                )
        );
    }

    @Test
    void qualifyAliasesWithGroupWhenArtifactIdsClash() {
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
                                    compileOnly 'io.dropwizard.metrics:metrics-core:3.2.5'
                                    compileOnly 'io.dropwizard.metrics5:metrics-core:5.0.0-rc17'
                                }
                                """,
                        """
                                plugins {
                                    id 'java'
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    compileOnly libs.dropwizard.metrics.core
                                    compileOnly libs.dropwizard.metrics5.core
                                }
                                """,
                        spec -> spec.path("build.gradle")
                ),
                toml(
                        doesNotExist(),
                        """
                                [versions]
                                dropwizard-metrics-core = "3.2.5"
                                dropwizard-metrics5-core = "5.0.0-rc17"

                                [libraries]
                                dropwizard-metrics-core = { group = "io.dropwizard.metrics", name = "metrics-core", version.ref = "dropwizard-metrics-core" }
                                dropwizard-metrics5-core = { group = "io.dropwizard.metrics5", name = "metrics-core", version.ref = "dropwizard-metrics5-core" }
                                """,
                        spec -> spec.path("gradle/libs.versions.toml")
                )
        );
    }

    @Test
    void keepDeclaredVersionWhenProjectsDisagree() {
        rewriteRun(
                settingsGradle(
                        """
                                rootProject.name = 'test'
                                include 'a'
                                include 'b'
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
                                    testImplementation 'junit:junit:3.8.1'
                                }
                                """,
                        spec -> spec.path("a/build.gradle")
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
                                    testImplementation 'junit:junit:4.13.1'
                                }
                                """,
                        """
                                plugins {
                                    id 'java'
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    testImplementation libs.junit
                                }
                                """,
                        spec -> spec.path("b/build.gradle")
                ),
                toml(
                        doesNotExist(),
                        """
                                [versions]
                                junit = "4.13.1"

                                [libraries]
                                junit = { group = "junit", name = "junit", version.ref = "junit" }
                                """,
                        spec -> spec.path("gradle/libs.versions.toml")
                )
        );
    }

    @Test
    void keepVersionPropertyReferencedByUnmigratedDeclaration() {
        rewriteRun(
                properties(
                        """
                                junit3Version=3.8.1
                                junit4Version=4.13.1
                                """,
                        """
                                junit3Version=3.8.1
                                """,
                        spec -> spec.path("gradle.properties")
                ),
                settingsGradle(
                        """
                                rootProject.name = 'test'
                                include 'a'
                                include 'b'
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
                                    testImplementation "junit:junit:$junit3Version"
                                }
                                """,
                        spec -> spec.path("a/build.gradle")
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
                                    testImplementation "junit:junit:$junit4Version"
                                }
                                """,
                        """
                                plugins {
                                    id 'java'
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    testImplementation libs.junit
                                }
                                """,
                        spec -> spec.path("b/build.gradle")
                ),
                toml(
                        doesNotExist(),
                        """
                                [versions]
                                junit = "4.13.1"

                                [libraries]
                                junit = { group = "junit", name = "junit", version.ref = "junit" }
                                """,
                        spec -> spec.path("gradle/libs.versions.toml")
                )
        );
    }

    @Test
    void keepParenthesesOfDeclarations() {
        rewriteRun(
                buildGradle(
                        """
                                plugins {
                                    id 'java-library'
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    api("com.google.guava:guava:33.0.0-jre")
                                    implementation 'org.slf4j:slf4j-api:2.0.13'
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
                                    api(libs.guava)
                                    implementation libs.slf4j.api
                                }
                                """
                ),
                toml(
                        doesNotExist(),
                        """
                                [versions]
                                guava = "33.0.0-jre"
                                slf4j-api = "2.0.13"

                                [libraries]
                                guava = { group = "com.google.guava", name = "guava", version.ref = "guava" }
                                slf4j-api = { group = "org.slf4j", name = "slf4j-api", version.ref = "slf4j-api" }
                                """,
                        spec -> spec.path("gradle/libs.versions.toml")
                )
        );
    }

    @Test
    void doNotMigrateBuildscriptClasspath() {
        rewriteRun(
                buildGradle(
                        """
                                buildscript {
                                    repositories {
                                        mavenCentral()
                                    }
                                    dependencies {
                                        classpath 'com.google.guava:guava:33.0.0-jre'
                                    }
                                }

                                plugins {
                                    id 'java'
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation 'org.slf4j:slf4j-api:2.0.13'
                                }
                                """,
                        """
                                buildscript {
                                    repositories {
                                        mavenCentral()
                                    }
                                    dependencies {
                                        classpath 'com.google.guava:guava:33.0.0-jre'
                                    }
                                }

                                plugins {
                                    id 'java'
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation libs.slf4j.api
                                }
                                """
                ),
                toml(
                        doesNotExist(),
                        """
                                [versions]
                                slf4j-api = "2.0.13"

                                [libraries]
                                slf4j-api = { group = "org.slf4j", name = "slf4j-api", version.ref = "slf4j-api" }
                                """,
                        spec -> spec.path("gradle/libs.versions.toml")
                )
        );
    }

    @Test
    void doNotMigrateBuildSrc() {
        rewriteRun(
                buildGradle(
                        """
                                plugins {
                                    id 'java'
                                }

                                repositories {
                                    mavenCentral()
                                }
                                """,
                        spec -> spec.path("buildSrc/build.gradle")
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
                        spec -> spec.path("buildSrc/src/main/groovy/conventions.gradle")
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
                                    implementation 'org.slf4j:slf4j-api:2.0.13'
                                }
                                """,
                        """
                                plugins {
                                    id 'java'
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation libs.slf4j.api
                                }
                                """
                ),
                toml(
                        doesNotExist(),
                        """
                                [versions]
                                slf4j-api = "2.0.13"

                                [libraries]
                                slf4j-api = { group = "org.slf4j", name = "slf4j-api", version.ref = "slf4j-api" }
                                """,
                        spec -> spec.path("gradle/libs.versions.toml")
                )
        );
    }

    @Test
    void keepPropertyReferencedOutsideDependencies() {
        rewriteRun(
                properties(
                        """
                                guavaVersion=33.0.0-jre
                                """,
                        spec -> spec.path("gradle.properties")
                ),
                buildGradle(
                        """
                                plugins {
                                    id 'java'
                                }

                                repositories {
                                    mavenCentral()
                                }

                                description = "Built with Guava $guavaVersion"

                                dependencies {
                                    implementation "com.google.guava:guava:$guavaVersion"
                                }
                                """,
                        """
                                plugins {
                                    id 'java'
                                }

                                repositories {
                                    mavenCentral()
                                }

                                description = "Built with Guava $guavaVersion"

                                dependencies {
                                    implementation libs.guava
                                }
                                """
                ),
                toml(
                        doesNotExist(),
                        """
                                [versions]
                                guava = "33.0.0-jre"

                                [libraries]
                                guava = { group = "com.google.guava", name = "guava", version.ref = "guava" }
                                """,
                        spec -> spec.path("gradle/libs.versions.toml")
                )
        );
    }

    @Test
    void ignorePropertyMentionedInComment() {
        rewriteRun(
                properties(
                        """
                                guavaVersion=33.0.0-jre
                                """,
                        """
                                """,
                        spec -> spec.path("gradle.properties")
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
                                    // guavaVersion = '32.1.3-jre' fails on Java 8
                                    implementation "com.google.guava:guava:$guavaVersion"
                                }
                                """,
                        """
                                plugins {
                                    id 'java'
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    // guavaVersion = '32.1.3-jre' fails on Java 8
                                    implementation libs.guava
                                }
                                """
                ),
                toml(
                        doesNotExist(),
                        """
                                [versions]
                                guava = "33.0.0-jre"

                                [libraries]
                                guava = { group = "com.google.guava", name = "guava", version.ref = "guava" }
                                """,
                        spec -> spec.path("gradle/libs.versions.toml")
                )
        );
    }

    @Test
    void keepPropertyReferencedInDependencyClosure() {
        rewriteRun(
                properties(
                        """
                                guavaVersion=33.0.0-jre
                                """,
                        spec -> spec.path("gradle.properties")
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
                                    implementation("com.google.guava:guava:$guavaVersion") {
                                        because "Guava $guavaVersion fixes a CVE"
                                    }
                                }
                                """,
                        """
                                plugins {
                                    id 'java'
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation(libs.guava) {
                                        because "Guava $guavaVersion fixes a CVE"
                                    }
                                }
                                """
                ),
                toml(
                        doesNotExist(),
                        """
                                [versions]
                                guava = "33.0.0-jre"

                                [libraries]
                                guava = { group = "com.google.guava", name = "guava", version.ref = "guava" }
                                """,
                        spec -> spec.path("gradle/libs.versions.toml")
                )
        );
    }

    @Test
    void ignoreCatalogOfIncludedBuild() {
        rewriteRun(
                toml(
                        """
                                [versions]
                                guava = "33.0.0-jre"

                                [libraries]
                                guava-lib = { group = "com.google.guava", name = "guava", version.ref = "guava" }
                                """,
                        spec -> spec.path("build-logic/gradle/libs.versions.toml")
                ),
                settingsGradle(
                        """
                                rootProject.name = 'build-logic'
                                """,
                        spec -> spec.path("build-logic/settings.gradle")
                ),
                settingsGradle(
                        """
                                rootProject.name = 'test'
                                includeBuild 'build-logic'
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

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation libs.guava
                                }
                                """
                ),
                toml(
                        doesNotExist(),
                        """
                                [versions]
                                guava = "33.0.0-jre"

                                [libraries]
                                guava = { group = "com.google.guava", name = "guava", version.ref = "guava" }
                                """,
                        spec -> spec.path("gradle/libs.versions.toml")
                )
        );
    }

    @Nested
    class NoChange {

        @Test
        void doesNotProcessFilesExcludedByPreconditions() {
            rewriteRun(
                    java(
                            """
                                    package com.example;

                                    public class Example {
                                        public void method() {
                                            String dep = "org.springframework:spring-core:5.3.0";
                                        }
                                    }
                                    """
                    )
            );
        }

        @Test
        void doNotMigrateIncludedBuildBesideRootBuild() {
            rewriteRun(
                    settingsGradle(
                            """
                                    rootProject.name = 'build-logic'
                                    """,
                            spec -> spec.path("build-logic/settings.gradle")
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
                            spec -> spec.path("build-logic/build.gradle")
                    ),
                    settingsGradle(
                            """
                                    rootProject.name = 'test'
                                    includeBuild 'build-logic'
                                    """
                    )
            );
        }

        @Test
        void doNotMigrateMapNotationVersionFromScriptVariable() {
            rewriteRun(
                    buildGradle(
                            """
                                    plugins {
                                        id 'java'
                                    }

                                    repositories {
                                        mavenCentral()
                                    }

                                    ext.guavaVersion = '33.0.0-jre'

                                    dependencies {
                                        implementation version: guavaVersion, group: 'com.google.guava', name: 'guava'
                                    }
                                    """
                    )
            );
        }
    }
}
