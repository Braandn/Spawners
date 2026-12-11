import com.diffplug.spotless.LineEnding

plugins {
    `java-library`
    id("com.gradleup.shadow") version "9.6.1"
    id("com.diffplug.spotless") version "8.12.0"
}

// Build switches, all overridable with -P (CI builds one jar per Minecraft version):
//   ./gradlew build -PpaperVersion=26.3.build.273-stable -PmcVersion=26.3 -PjavaVersion=25 -Prevision=2.0.0
val paperVersion = providers.gradleProperty("paperVersion").getOrElse("1.21.11-R0.1-SNAPSHOT")
val mcVersion = providers.gradleProperty("mcVersion").getOrElse("1.21.11")
val javaVersion = providers.gradleProperty("javaVersion").getOrElse("21").toInt()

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
}

tasks.withType<JavaCompile>().configureEach {
    options.release = javaVersion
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
    archiveVersion = mcVersion
    archiveClassifier = ""
    mergeServiceFiles()
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
}

tasks.build {
    dependsOn(tasks.shadowJar)
}

// Like the Maven setup, formatting is checked on demand (`./gradlew spotlessCheck`), not as part of `build`.
spotless {
    isEnforceCheck = false
    lineEndings = LineEnding.UNIX
    java {
        googleJavaFormat()
    }
}
