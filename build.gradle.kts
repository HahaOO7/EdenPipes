import xyz.jpenilla.runpaper.task.RunServer
import java.time.Duration

plugins {
    id("java-library")
    id("com.gradleup.shadow") version "9.6.1"
    id("xyz.jpenilla.run-paper") version "3.1.0"
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:26.3.build.+")
    testImplementation("io.papermc.paper:paper-api:26.3.build.+")
    testImplementation("org.junit.jupiter:junit-jupiter:6.1.1")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:6.1.1")
}

tasks.test {
    useJUnitPlatform()
}

java {
    toolchain.languageVersion = JavaLanguageVersion.of(25)
}

tasks {
    build {
        dependsOn(shadowJar)
    }

    runServer {
        // Configure the Minecraft version for our task.
        // This is the only required configuration besides applying the plugin.
        // Your plugin's jar (or shadowJar if present) will be used automatically.
        minecraftVersion("26.3")
        jvmArgs("-Xms2G", "-Xmx2G", "-Dcom.mojang.eula.agree=true")
    }

    processResources {
        val props = mapOf("version" to version)
        filesMatching("plugin.yml") {
            expand(props)
        }
    }
}

// ---------------------------------------------------------------------------
// Live-server e2e harness (src/e2e): a second plugin that boots with EdenPipes,
// builds pipe systems block-by-block, pulses them via a real lever, asserts the
// resulting inventories, writes a JSON report, and shuts the server down.
// Run with: ./gradlew e2eTest
// ---------------------------------------------------------------------------

val e2eSourceSet = sourceSets.create("e2e") {
    java.setSrcDirs(listOf("src/e2e/java"))
    resources.setSrcDirs(listOf("src/e2e/resources"))
    compileClasspath += sourceSets.main.get().output
    runtimeClasspath += sourceSets.main.get().output
}

dependencies {
    add("e2eCompileOnly", "io.papermc.paper:paper-api:26.3.build.+")
}

val e2eJar = tasks.register<Jar>("e2eJar") {
    group = "verification"
    description = "EdenPipes live-server e2e harness plugin jar"
    archiveFileName.set("EdenPipesE2E.jar")
    from(e2eSourceSet.output)
    dependsOn(e2eSourceSet.classesTaskName)
}

val e2eRunDir = layout.projectDirectory.dir("run-e2e")

/** Fresh isolated server dir per run: void-flat world, offline mode, no port clash with runServer. */
val prepareE2eRun = tasks.register("prepareE2eRun") {
    notCompatibleWithConfigurationCache("writes the e2e server directory from script state")
    group = "verification"
    description = "Reset the isolated e2e server directory (run-e2e)"
    doLast {
        val dir = e2eRunDir.asFile
        dir.deleteRecursively()
        dir.mkdirs()
        File(dir, "eula.txt").writeText("eula=true\n")
        File(dir, "server.properties").writeText(
            """
            online-mode=false
            server-port=25566
            level-name=world
            level-seed=42
            level-type=minecraft\:flat
            generator-settings={"preset":"minecraft:the_void","biomes":{"type":"minecraft:single_biome","biome":"minecraft:plains"},"features":false,"layers":[]}
            spawn-protection=0
            max-players=2
            view-distance=4
            simulation-distance=4
            difficulty=easy
            gamemode=survival
            motd=EdenPipes E2E
            enable-status=true
            """.trimIndent() + "\n"
        )
    }
}

val runServerE2e = tasks.register<RunServer>("runServerE2e") {
    group = "verification"
    description = "Boot a Paper server with EdenPipes + the e2e harness (harness shuts it down)"
    dependsOn(prepareE2eRun, tasks.named("shadowJar"), e2eJar)
    minecraftVersion("26.3")
    runDirectory(e2eRunDir.asFile)
    pluginJars(
        tasks.named<Jar>("shadowJar").flatMap { it.archiveFile },
        e2eJar.flatMap { it.archiveFile },
    )
    jvmArgs(
        "-Xms1G", "-Xmx1G",
        "-Dcom.mojang.eula.agree=true",
        "-Deden.e2e.report=${e2eRunDir.asFile.absolutePath}/e2e-report.json",
    )
    timeout.set(Duration.ofMinutes(5))
}

tasks.register("e2eTest") {
    notCompatibleWithConfigurationCache("reads the harness report written by the server run")
    group = "verification"
    description = "Run live-server e2e scenarios; fails the build if any scenario fails"
    dependsOn(runServerE2e)
    doLast {
        val report = File(e2eRunDir.asFile, "e2e-report.json")
        if (!report.exists()) {
            throw GradleException("e2e harness produced no report at $report — did the server start? See run-e2e/logs/latest.log")
        }
        val text = report.readText()
        println(text)
        val failures = Regex(""""failures":\s*(\d+)""").find(text)?.groupValues?.get(1)?.toIntOrNull()
            ?: throw GradleException("e2e report at $report has no failures count:\n$text")
        if (failures > 0) {
            throw GradleException("EdenPipes e2e: $failures scenario(s) failed — see report above and run-e2e/logs/latest.log")
        }
    }
}
