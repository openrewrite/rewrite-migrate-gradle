plugins {
    id("org.openrewrite.build.recipe-library") version "latest.release"
    id("org.openrewrite.build.moderne-source-available-license") version "latest.release"
}

group = "org.openrewrite.recipe"
description = "Migrate to later Gradle versions. Automatically."

repositories {
    maven {
        url = uri("https://repo.gradle.org/gradle/libs-releases/")
        content {
            includeModule("org.gradle", "gradle-tooling-api")
        }
    }
}

val rewriteVersion = rewriteRecipe.rewriteVersion.get()
dependencies {
    implementation(platform("org.openrewrite:rewrite-bom:${rewriteVersion}"))
    implementation("org.openrewrite:rewrite-gradle")
    implementation("org.openrewrite:rewrite-groovy")
    implementation("org.openrewrite:rewrite-java")
    implementation("org.openrewrite:rewrite-kotlin")
    implementation("org.openrewrite:rewrite-properties")

    testImplementation("org.openrewrite:rewrite-ruby")
    testImplementation("org.openrewrite:rewrite-test")
    testImplementation("org.openrewrite.gradle.tooling:model:${rewriteVersion}")
    // The Tooling API the model's assertions drive, alone. gradleApi() and gradleTestKit() would also put the Gradle
    // API on the test classpath, which is not on the classpath of a recipe run.
    testRuntimeOnly("org.gradle:gradle-tooling-api:${gradle.gradleVersion}")
}
