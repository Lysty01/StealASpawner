plugins {
    java
}

val paperVersion = "1.21.11-R0.1-SNAPSHOT"
val javaVersion = 21

// Runtime libraries. They are NOT shaded into the plugin jar: Paper downloads them at startup
// through the `libraries` list of plugin.yml, which is generated from these versions.
// See docs/ARCHITECTURE.md ("Packaging des dépendances").
val hikariVersion = "7.1.0"
val mariadbVersion = "4.0.0"
val flywayVersion = "13.13.0"
val runtimeLibraries = listOf(
    "com.zaxxer:HikariCP:$hikariVersion",
    "org.mariadb.jdbc:mariadb-java-client:$mariadbVersion",
    "org.flywaydb:flyway-core:$flywayVersion",
    "org.flywaydb:flyway-mysql:$flywayVersion",
)

val testcontainersVersion = "2.0.5"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

sourceSets {
    create("integrationTest") {
        compileClasspath += sourceSets.main.get().output + sourceSets.test.get().output
        runtimeClasspath += sourceSets.main.get().output + sourceSets.test.get().output
    }
}

val integrationTestImplementation: Configuration by configurations.getting {
    extendsFrom(configurations.testImplementation.get())
}
val integrationTestRuntimeOnly: Configuration by configurations.getting {
    extendsFrom(configurations.testRuntimeOnly.get())
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:$paperVersion")
    runtimeLibraries.forEach { compileOnly(it) }

    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("org.mockbukkit.mockbukkit:mockbukkit-v1.21:4.116.3")
    testImplementation("io.papermc.paper:paper-api:$paperVersion")
    runtimeLibraries.forEach { testImplementation(it) }

    integrationTestImplementation("org.testcontainers:testcontainers:$testcontainersVersion")
    integrationTestImplementation("org.testcontainers:testcontainers-mariadb:$testcontainersVersion")
    integrationTestImplementation("org.testcontainers:testcontainers-junit-jupiter:$testcontainersVersion")
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(javaVersion))
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(javaVersion)
}

tasks.processResources {
    val props = mapOf(
        "version" to project.version.toString(),
        "libraries" to runtimeLibraries.joinToString("\n") { "  - $it" },
    )
    inputs.properties(props)
    filteringCharset = "UTF-8"
    filesMatching("plugin.yml") {
        expand(props)
    }
}

tasks.test {
    useJUnitPlatform()
}

// MariaDB integration tests: ./gradlew integrationTest
// Uses Testcontainers (Docker) by default, or an external MariaDB when SAS_IT_MARIADB_HOST is set
// (see src/integrationTest/README.md). Not part of `build`, because it needs Docker or MariaDB;
// GitHub Actions runs it on every pull request.
val integrationTest by tasks.registering(Test::class) {
    description = "Runs the MariaDB integration tests."
    group = "verification"
    testClassesDirs = sourceSets["integrationTest"].output.classesDirs
    classpath = sourceSets["integrationTest"].runtimeClasspath
    useJUnitPlatform()
    shouldRunAfter(tasks.test)
    outputs.upToDateWhen { false }
    testLogging {
        events("passed", "skipped", "failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }

    // Never report a green build for integration tests that did not really run.
    val totals = LongArray(3) // tests, skipped, failed
    addTestListener(object : TestListener {
        override fun beforeSuite(suite: TestDescriptor) {}
        override fun beforeTest(testDescriptor: TestDescriptor) {}
        override fun afterTest(testDescriptor: TestDescriptor, result: TestResult) {}
        override fun afterSuite(suite: TestDescriptor, result: TestResult) {
            if (suite.parent == null) {
                totals[0] += result.testCount
                totals[1] += result.skippedTestCount
                totals[2] += result.failedTestCount
            }
        }
    })
    doLast {
        logger.lifecycle("Integration tests: ${totals[0]} run, ${totals[1]} skipped, ${totals[2]} failed.")
        if (totals[0] == 0L) throw GradleException("No integration test was executed.")
        if (totals[1] > 0L) throw GradleException("${totals[1]} integration test(s) were skipped; skipped tests are not allowed.")
    }
}

apply(from = "gradle/docs-check.gradle.kts")
