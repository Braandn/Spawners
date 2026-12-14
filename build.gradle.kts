import com.diffplug.spotless.LineEnding
import io.papermc.hangarpublishplugin.model.Platforms

plugins {
    `java-library`
    id("com.gradleup.shadow") version "9.6.1"
    id("com.diffplug.spotless") version "8.12.0"
    id("io.papermc.hangar-publish-plugin") version "0.1.4"
}

// One jar runs on every supported Minecraft version (1.21.11, 26.1.1, 26.2, 26.3).
// It compiles against the oldest supported Paper API and emits Java 21 bytecode.
// CI also compiles and tests against each newer API to catch API breaks:
//   ./gradlew build -PpaperVersion=26.3.build.273-stable -PjavaVersion=25
val paperVersion = providers.gradleProperty("paperVersion").getOrElse("1.21.11-R0.1-SNAPSHOT")
// JDK used to compile and test; 26.x Paper API class files need 25.
val javaVersion = providers.gradleProperty("javaVersion").getOrElse("21").toInt()
// Bytecode level of the jar: the Java version of the oldest supported server.
val javaRelease = 21

group = "de.braandn"
version = providers.gradleProperty("revision").getOrElse("2.0.0")

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:$paperVersion")
    implementation("org.xerial:sqlite-jdbc:3.54.1.0")

    testImplementation("io.papermc.paper:paper-api:$paperVersion")
    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(javaVersion)
    }
    // A compatibility check compiles Java 21 bytecode against a Java 25 Paper API.
    if (javaVersion > javaRelease) {
        disableAutoTargetJvm()
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release = javaRelease
    options.encoding = "UTF-8"
}

tasks.test {
    useJUnitPlatform()
}

tasks.processResources {
    val pluginVersion = project.version.toString()
    inputs.property("version", pluginVersion)
    filesMatching("plugin.yml") {
        expand(mapOf("version" to pluginVersion))
    }
}

tasks.jar {
    enabled = false
}

tasks.shadowJar {
    archiveBaseName = "Spawners"
    archiveVersion = project.version.toString()
    archiveClassifier = ""
    mergeServiceFiles()
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
    // Hangar rejects an upload whose uncompressed files exceed 21 MB. sqlite-jdbc
    // bundles a native library per OS and CPU; keep the ones a Paper server uses.
    exclude(
        "org/sqlite/native/FreeBSD/**",
        "org/sqlite/native/Linux/arm/**",
        "org/sqlite/native/Linux/armv6/**",
        "org/sqlite/native/Linux/armv7/**",
        "org/sqlite/native/Linux/ppc64/**",
        "org/sqlite/native/Linux/riscv64/**",
        "org/sqlite/native/Linux/x86/**",
        "org/sqlite/native/Linux-Musl/aarch64/**",
        "org/sqlite/native/Linux-Musl/x86/**",
        "org/sqlite/native/Mac/**",
        "org/sqlite/native/Windows/aarch64/**",
        "org/sqlite/native/Windows/armv7/**",
        "org/sqlite/native/Windows/x86/**",
    )
}

tasks.build {
    dependsOn(tasks.shadowJar)
}

// Release builds are explicit (`-PhangarChannel=Release`, used by the tag workflow).
// Every other build, including pushes to main, goes to Snapshot so development
// builds never land on the Release channel. Snapshot versions get a unique suffix.
val hangarRelease = providers.gradleProperty("hangarChannel")
    .orElse("Snapshot")
    .map { it.equals("Release", ignoreCase = true) }
val hangarVersion = hangarRelease.flatMap { release ->
    if (release) {
        providers.provider { project.version.toString() }
    } else {
        providers.environmentVariable("GITHUB_RUN_NUMBER")
            .map { runNumber -> "${project.version}+$runNumber" }
            .orElse("${project.version}+local")
    }
}
val hangarChangelog = hangarRelease.flatMap { release ->
    if (release) {
        providers.fileContents(layout.projectDirectory.file("CHANGELOG.md")).asText.map { text ->
            changelogSection(text, project.version.toString()).ifBlank {
                "Release ${project.version}."
            }
        }
    } else {
        providers.exec {
            workingDir(layout.projectDirectory.asFile)
            commandLine("git", "log", "-1", "--pretty=%B")
            isIgnoreExitValue = true
        }.standardOutput.asText.map { it.trim().ifBlank { "Snapshot ${project.version}." } }
    }
}

hangarPublish {
    publications.register("plugin") {
        version.set(hangarVersion)
        channel.set(hangarRelease.map { release -> if (release) "Release" else "Snapshot" })
        changelog.set(hangarChangelog)
        id.set("braandn/Spawners")
        apiKey.set(providers.environmentVariable("HANGAR_API_TOKEN"))
        platforms {
            register(Platforms.PAPER) {
                jar.set(tasks.shadowJar.flatMap { it.archiveFile })
                platformVersions.set(
                    providers.gradleProperty("hangarPaperVersions")
                        .map { raw -> raw.split(",").map(String::trim).filter(String::isNotEmpty) },
                )
            }
        }
        pages.resourcePage(providers.fileContents(layout.projectDirectory.file("README.md")).asText)
    }
}

fun changelogSection(text: String, version: String): String {
    val body = ArrayList<String>()
    var found = false
    for (line in text.lineSequence()) {
        if (line.startsWith("## [$version]")) {
            found = true
            continue
        }
        if (found && line.startsWith("## [")) {
            break
        }
        if (found) {
            body += line
        }
    }
    return body.joinToString("\n").trim()
}

// Like the Maven setup, formatting is checked on demand (`./gradlew spotlessCheck`), not as part of `build`.
spotless {
    isEnforceCheck = false
    lineEndings = LineEnding.UNIX
    java {
        googleJavaFormat()
    }
}
