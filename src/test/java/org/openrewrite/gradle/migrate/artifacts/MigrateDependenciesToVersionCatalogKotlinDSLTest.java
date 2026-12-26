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

import static org.openrewrite.gradle.Assertions.buildGradleKts;
import static org.openrewrite.gradle.Assertions.settingsGradle;
import static org.openrewrite.gradle.toolingapi.Assertions.withToolingApi;
import static org.openrewrite.java.Assertions.java;
import static org.openrewrite.properties.Assertions.properties;
import static org.openrewrite.toml.Assertions.toml;

class MigrateDependenciesToVersionCatalogKotlinDSLTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.beforeRecipe(withToolingApi())
                .recipe(new MigrateDependenciesToVersionCatalog());
    }

    @DocumentExample
    @Test
    void migrateStringNotationDependencies() {
        rewriteRun(
                buildGradleKts(
                        """
                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation("org.springframework:spring-core:5.3.0")
                                    testImplementation("junit:junit:4.13.2")
                                    runtimeOnly("com.h2database:h2:1.4.200")
                                }
                                """,
                        """
                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation(libs.spring.core)
                                    testImplementation(libs.junit)
                                    runtimeOnly(libs.h2)
                                }
                                """,
                        spec -> spec.path("build.gradle.kts")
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
                buildGradleKts(
                        """
                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation(group = "org.apache.commons", name = "commons-lang3", version = "3.12.0")
                                    testImplementation(group = "org.mockito", name = "mockito-core", version = "4.6.1")
                                }
                                """,
                        """
                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation(libs.commons.lang3)
                                    testImplementation(libs.mockito.core)
                                }
                                """,
                        spec -> spec.path("build.gradle.kts")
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
                                rootProject.name = "test"
                                include("core")
                                include("test-utils")
                                """,
                        spec -> spec.path("settings.gradle.kts")
                ),
                buildGradleKts(
                        """
                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation(project(":core"))
                                    implementation("org.springframework:spring-core:5.3.0")
                                    testImplementation(project(":test-utils"))
                                }
                                """,
                        """
                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation(project(":core"))
                                    implementation(libs.spring.core)
                                    testImplementation(project(":test-utils"))
                                }
                                """,
                        spec -> spec.path("build.gradle.kts")
                ),
                buildGradleKts(
                        """
                                plugins {
                                    id("java")
                                }
                                """,
                        spec -> spec.path("core/build.gradle.kts")
                ),
                buildGradleKts(
                        """
                                plugins {
                                    id("java")
                                }
                                """,
                        spec -> spec.path("test-utils/build.gradle.kts")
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
                buildGradleKts(
                        """
                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation("org.springframework:spring-core:5.3.0")
                                    implementation(group = "org.springframework", name = "spring-context", version = "5.3.0")
                                    implementation("org.springframework:spring-web:5.3.0") {
                                        exclude(group = "commons-logging")
                                    }
                                }
                                """,
                        """
                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation(libs.spring.core)
                                    implementation(libs.spring.context)
                                    implementation(libs.spring.web) {
                                        exclude(group = "commons-logging")
                                    }
                                }
                                """,
                        spec -> spec.path("build.gradle.kts")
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
                                unrelatedProperty=someValue
                                """,
                        """
                                unrelatedProperty=someValue
                                """,
                        spec -> spec.path("gradle.properties")
                ),
                buildGradleKts(
                        """
                                val junitVersion: String by project
                                val mockitoVersion: String by project

                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    testImplementation("junit:junit:$junitVersion")
                                    testImplementation(group = "org.mockito", name = "mockito-core", version = mockitoVersion)
                                }
                                """,
                        """
                                \n
                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    testImplementation(libs.junit)
                                    testImplementation(libs.mockito.core)
                                }
                                """,
                        spec -> spec.path("build.gradle.kts")
                ),
                toml(
                        doesNotExist(),
                        """
                                [versions]
                                junit = "4.13.2"
                                mockito-core = "4.6.1"

                                [libraries]
                                junit = { group = "junit", name = "junit", version.ref = "junit" }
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
                buildGradleKts(
                        """
                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation("com.google.guava:guava:31.0-jre")
                                    implementation("org.springframework:spring-core:5.3.0")
                                    testImplementation("junit:junit:4.13.2")
                                }
                                """,
                        """
                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation(libs.guava)
                                    implementation("org.springframework:spring-core:5.3.0")
                                    testImplementation("junit:junit:4.13.2")
                                }
                                """,
                        spec -> spec.path("build.gradle.kts")
                )
        );
    }

    @Test
    void referenceMultiSegmentAliasesWithNestedAccessors() {
        rewriteRun(
                buildGradleKts(
                        """
                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation("org.apache.logging.log4j:log4j-1.2-api:2.20.0")
                                    testImplementation("org.junit.jupiter:junit-jupiter-api:5.10.0")
                                }
                                """,
                        """
                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation(libs.log4j12.api)
                                    testImplementation(libs.junit.jupiter.api)
                                }
                                """,
                        spec -> spec.path("build.gradle.kts")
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
                buildGradleKts(
                        """
                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    compileOnly("io.dropwizard.metrics:metrics-core:3.2.5")
                                    compileOnly("io.dropwizard.metrics5:metrics-core:5.0.0-rc17")
                                }
                                """,
                        """
                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    compileOnly(libs.dropwizard.metrics.core)
                                    compileOnly(libs.dropwizard.metrics5.core)
                                }
                                """,
                        spec -> spec.path("build.gradle.kts")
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
                                rootProject.name = "test"
                                include("a")
                                include("b")
                                """,
                        spec -> spec.path("settings.gradle.kts")
                ),
                buildGradleKts(
                        """
                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    testImplementation("junit:junit:3.8.1")
                                }
                                """,
                        spec -> spec.path("a/build.gradle.kts")
                ),
                buildGradleKts(
                        """
                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    testImplementation("junit:junit:4.13.1")
                                }
                                """,
                        """
                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    testImplementation(libs.junit)
                                }
                                """,
                        spec -> spec.path("b/build.gradle.kts")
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
                                rootProject.name = "test"
                                include("a")
                                include("b")
                                """,
                        spec -> spec.path("settings.gradle.kts")
                ),
                buildGradleKts(
                        """
                                val junit3Version: String by project

                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    testImplementation("junit:junit:$junit3Version")
                                }
                                """,
                        spec -> spec.path("a/build.gradle.kts")
                ),
                buildGradleKts(
                        """
                                val junit4Version: String by project

                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    testImplementation("junit:junit:$junit4Version")
                                }
                                """,
                        """
                                \n
                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    testImplementation(libs.junit)
                                }
                                """,
                        spec -> spec.path("b/build.gradle.kts")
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
    void doNotMigrateVersionsFromScriptVariables() {
        rewriteRun(
                buildGradleKts(
                        """
                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                val junitVersion = "4.13.2"

                                dependencies {
                                    implementation("com.google.guava:guava:33.0.0-jre")
                                    testImplementation("junit:junit:$junitVersion")
                                }
                                """,
                        """
                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                val junitVersion = "4.13.2"

                                dependencies {
                                    implementation(libs.guava)
                                    testImplementation("junit:junit:$junitVersion")
                                }
                                """,
                        spec -> spec.path("build.gradle.kts")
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
    void doNotMigrateDependenciesConfiguredForOtherProjects() {
        rewriteRun(
                settingsGradle(
                        """
                                rootProject.name = "test"
                                include("a")
                                """,
                        spec -> spec.path("settings.gradle.kts")
                ),
                buildGradleKts(
                        """
                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation("org.slf4j:slf4j-api:2.0.13")
                                }

                                subprojects {
                                    apply(plugin = "java")
                                    repositories {
                                        mavenCentral()
                                    }
                                    dependencies {
                                        implementation("com.google.guava:guava:33.0.0-jre")
                                    }
                                }
                                """,
                        """
                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                dependencies {
                                    implementation(libs.slf4j.api)
                                }

                                subprojects {
                                    apply(plugin = "java")
                                    repositories {
                                        mavenCentral()
                                    }
                                    dependencies {
                                        implementation("com.google.guava:guava:33.0.0-jre")
                                    }
                                }
                                """,
                        spec -> spec.path("build.gradle.kts")
                ),
                buildGradleKts(
                        "",
                        spec -> spec.path("a/build.gradle.kts")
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
    void migrateDependenciesInConfigureOfTaskProvider() {
        rewriteRun(
                buildGradleKts(
                        """
                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                tasks.named("compileJava").configure {
                                    project.dependencies {
                                        implementation("com.google.guava:guava:33.0.0-jre")
                                    }
                                }
                                """,
                        """
                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                tasks.named("compileJava").configure {
                                    project.dependencies {
                                        implementation(libs.guava)
                                    }
                                }
                                """,
                        spec -> spec.path("build.gradle.kts")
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
    void keepPropertyReadThroughExtraPropertiesDelegate() {
        rewriteRun(
                properties(
                        """
                                junitVersion=4.13.2
                                """,
                        spec -> spec.path("gradle.properties")
                ),
                buildGradleKts(
                        """
                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                val junitVersion: String by project.extra

                                dependencies {
                                    testImplementation("junit:junit:$junitVersion")
                                }
                                """,
                        """
                                plugins {
                                    id("java")
                                }

                                repositories {
                                    mavenCentral()
                                }

                                val junitVersion: String by project.extra

                                dependencies {
                                    testImplementation(libs.junit)
                                }
                                """,
                        spec -> spec.path("build.gradle.kts")
                ),
                toml(
                        doesNotExist(),
                        """
                                [versions]
                                junit = "4.13.2"

                                [libraries]
                                junit = { group = "junit", name = "junit", version.ref = "junit" }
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
        void doNotMigrateVersionPropertyShadowedByScriptVariable() {
            rewriteRun(
                    properties(
                            """
                                    junitVersion=4.12
                                    """,
                            spec -> spec.path("gradle.properties")
                    ),
                    buildGradleKts(
                            """
                                    plugins {
                                        id("java")
                                    }

                                    repositories {
                                        mavenCentral()
                                    }

                                    val junitVersion = "4.13.2"

                                    dependencies {
                                        testImplementation("junit:junit:$junitVersion")
                                    }
                                    """,
                            spec -> spec.path("build.gradle.kts")
                    )
            );
        }

        @Test
        void doNotMigrateVersionPropertyShadowedByExtraDelegate() {
            rewriteRun(
                    properties(
                            """
                                    junitVersion=4.12
                                    """,
                            spec -> spec.path("gradle.properties")
                    ),
                    buildGradleKts(
                            """
                                    plugins {
                                        id("java")
                                    }

                                    repositories {
                                        mavenCentral()
                                    }

                                    val junitVersion by extra("4.13.2")

                                    dependencies {
                                        testImplementation("junit:junit:$junitVersion")
                                    }
                                    """,
                            spec -> spec.path("build.gradle.kts")
                    )
            );
        }
    }
}
