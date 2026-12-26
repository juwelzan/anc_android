plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    explicitApi()
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
        allWarningsAsErrors = true
    }
}

// Offline benchmark code. Kept out of `main` so it never ships in the app.
val bench: SourceSet by sourceSets.creating {
    compileClasspath += sourceSets.main.get().output
    runtimeClasspath += sourceSets.main.get().output
}

configurations["benchImplementation"].extendsFrom(configurations.implementation.get())

dependencies {
    testImplementation(kotlin("test"))
    testImplementation(bench.output)
}

tasks.test {
    useJUnitPlatform()
    testLogging {
        events("failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// Usage: ./gradlew :audiocore:renderBenchmark --args="<inputDir> <outputDir>"
tasks.register<JavaExec>("renderBenchmark") {
    group = "verification"
    description = "Runs every WAV file in a folder through the processing variants under test."
    classpath = bench.runtimeClasspath
    mainClass = "com.softwareanc.audiocore.bench.RenderBenchmarkKt"
}
