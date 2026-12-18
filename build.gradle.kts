import com.google.gson.Gson
import com.google.gson.JsonObject
import org.apache.log4j.LogManager
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.*
import javax.net.ssl.HttpsURLConnection
import kotlin.io.path.createDirectories

// Inspired by https://gitlab.com/supersaiyansubtlety-group/minecraft-mods/sss_mod_gradle/-/blob/18a6c4c0fa75603fe7ba0e508439a55381ead45e/plugin/src/main/java/net/sssubtlety/sss_mod_gradle/plugin/RunConfigHelperPlugin.java
val mixinJavaagentArgFile = file(".gradle/mixin-javaagent-arg.txt")

plugins {
    id("net.fabricmc.fabric-loom") version System.getProperty("loom_version")
    id("java")
    kotlin("jvm").version(System.getProperty("kotlin_version"))
}

base { archivesName.set(project.extra["archives_base_name"] as String) }
version = project.extra["mod_version"] as String
group = project.extra["maven_group"] as String
repositories {
    maven("https://jitpack.io")
    maven {
        name = "Terraformers"
        setUrl("https://maven.terraformersmc.com/")
    }
}
dependencies {
    minecraft("com.mojang:minecraft:${project.extra["minecraft_version"]}")
    implementation("net.fabricmc:fabric-loader:${project.extra["loader_version"]}")
    implementation("net.fabricmc.fabric-api:fabric-api:${project.extra["fabric_version"]}")
    implementation("net.fabricmc:fabric-language-kotlin:${project.extra["fabric_language_kotlin_version"]}")

    compileOnly("com.terraformersmc:modmenu:${project.extra["modmenu_version"]}")

    api("org.eclipse.lsp4j:org.eclipse.lsp4j:0.24.0")
    include("org.eclipse.lsp4j:org.eclipse.lsp4j:0.24.0")
    include("org.eclipse.lsp4j:org.eclipse.lsp4j.jsonrpc:0.24.0")
    include("org.eclipse.xtext:org.eclipse.xtext.xbase.lib:2.40.0")
    api("org.eclipse.lsp4j:org.eclipse.lsp4j.debug:0.24.0")
    include("org.eclipse.lsp4j:org.eclipse.lsp4j.debug:0.24.0")
    include("org.eclipse.lsp4j:org.eclipse.lsp4j.jsonrpc.debug:0.24.0")

    // Only use within PartialIdGeneratorServiceImpl or other services with the purpose of interacting with PartialIdAutocomplete
    compileOnly("com.github.Papierkorb2292:PartialIdAutocomplete:1.2.0") {
        exclude("com.terraformersmc", "modmenu")
    }

    // Only for tests in dev environment
    implementation("io.github.java-diff-utils:java-diff-utils:4.12")
    implementation("com.fasterxml.jackson.core:jackson-core:2.20.0")
    implementation("com.fasterxml.jackson.core:jackson-annotations:2.20")
    implementation("com.fasterxml.jackson.core:jackson-databind:2.20.0")
    implementation("com.fasterxml.jackson.datatype:jackson-datatype-jdk8:2.20.0")
}
loom {
    accessWidenerPath.fileValue(file("src/main/resources/command_crafter.accesswidener"))
    log4jConfigs.from("log4j-dev.xml")
    splitEnvironmentSourceSets()
    mods {
        create("commandcrafter") {
            sourceSet("main")
            sourceSet("client")
        }
    }

    runs {
        configureEach {
            preferGradleTask.set(false)
        }

        if(!Files.isDirectory(Path.of("build/gametest")))
            Path.of("build/gametest").createDirectories()
        create("gametest") {
            server()
            generateRunConfig.set(true)
            sourceSet.set("main")
            displayName.set("Game Test")
            jvmArguments.addAll(
                "-Dfabric-api.gametest",
                "-Dfabric-api.gametest.report-file=${project.layout.buildDirectory}/junit.xml",
                "-Dfabric-api.gametest.filter=command_crafter:test_command_crafter_*",
                "-XX:+AllowEnhancedClassRedefinition",
                "-XX:+IgnoreUnrecognizedVMOptions"
            ) // Enable enhanced class redefinition of Jetbrains JVM
            runDirectory.set(file("build/gametest"))
        }

        create("benchmark") {
            server()
            generateRunConfig.set(true)
            sourceSet.set("main")
            displayName.set("Benchmark")
            jvmArguments.addAll(
                "-Dfabric-api.gametest",
                "-Dfabric-api.gametest.report-file=${project.layout.buildDirectory}/junit.xml",
                "-Dfabric-api.gametest.filter=command_crafter:benchmark_command_crafter_*",
                "-XX:+AllowEnhancedClassRedefinition",
                "-XX:+IgnoreUnrecognizedVMOptions"
            ) // Enable enhanced class redefinition of Jetbrains JVM
            runDirectory.set(file("build/gametest"))
        }

        getByName("client") {
            jvmArguments.addAll(
                "@$mixinJavaagentArgFile",
                "-XX:+AllowEnhancedClassRedefinition",
                "-XX:+IgnoreUnrecognizedVMOptions"
            ) // Enable enhanced class redefinition of Jetbrains JVM
            val devUsername = project.extra["dev_username"] as String
            programArguments.add("--username=$devUsername")
            val uuid = fetchPlayerUUID(devUsername)
            if(uuid != null)
                programArguments.add("--uuid=$uuid")
        }

        getByName("server") {
            jvmArguments.addAll(
                "@$mixinJavaagentArgFile",
                "-XX:+AllowEnhancedClassRedefinition",
                "-XX:+IgnoreUnrecognizedVMOptions"
            ) // Enable enhanced class redefinition of Jetbrains JVM
        }
    }
}
tasks {
    val javaVersion = JavaVersion.toVersion((project.extra["java_version"] as String).toInt())
    withType<JavaCompile> {
        options.encoding = "UTF-8"
        sourceCompatibility = javaVersion.toString()
        targetCompatibility = javaVersion.toString()
        options.release.set(javaVersion.toString().toInt())
    }
    withType<KotlinJvmCompile>().configureEach {
        compilerOptions {
            jvmTarget.set(JvmTarget.fromTarget(javaVersion.toString()))
            freeCompilerArgs.add("-Xjspecify-annotations=warn")
        }
    }
    jar { from("LICENSE") { rename { "${it}_${base.archivesName.get()}" } } }
    jar { from("README.md") }
    jar { from("GSON_LICENSE") }
    jar { from("LSP4J_LICENSE") }
    processResources {
        outputs.upToDateWhen { false } // Cause I'm dynamically computing the values to insert
        filesMatching("fabric.mod.json") {
            var version = project.extra["mod_version"] as String
            if(project.hasProperty("isDevBuild")) // For dev builds, append the build time to the version, because I usually don't manually bump the version number for them
                version += "+${System.currentTimeMillis() / 1000}"
            expand("version" to version)
        }
    }

    java {
        toolchain { languageVersion.set(JavaLanguageVersion.of(javaVersion.toString())) }
        sourceCompatibility = javaVersion
        targetCompatibility = javaVersion
        withSourcesJar()
    }

    register("buildDev", GradleBuild::class) {
        // Dev build only includes the Minecraft version, mod version is replaced with the "dev" string to make the file easier to replace
        startParameter.projectProperties = mapOf("mod_version" to "dev+${(version as String).substringAfter('+')}", "isDevBuild" to "true")
        tasks = listOf("build")
    }

    val createMixinJavaArgFileTask = register("createMixinJavaAgentArgFile") {
        val compileClasspathFiles = files(configurations.named("compileClasspath"))
        val mixinLibraryFile = compileClasspathFiles.filter { file ->
            file.toString().contains("sponge-mixin")
        }.singleFile
        Files.write(Path.of(mixinJavaagentArgFile.absolutePath), listOf("-javaagent:${mixinLibraryFile.absolutePath}"))
    }
    getByName("ideaSyncTask").dependsOn(createMixinJavaArgFileTask)
    getByName("processResources").dependsOn(createMixinJavaArgFileTask)
}

fun fetchPlayerUUID(playerName: String): UUID? {
    val logger = LogManager.getLogger("PlayerFetcher")
    try {
        val url = URI("https://api.mojang.com/users/profiles/minecraft/$playerName").toURL()
        val con = url.openConnection() as HttpsURLConnection
        con.requestMethod = "GET"
        val statusCode = con.responseCode
        if(statusCode != 200) {
            logger.error("Received unexpected status code when fetching UUID for player $playerName: $statusCode")
            return null
        }
        val responseJson = Gson().fromJson(con.inputStream.reader(), JsonObject::class.java)
        if(responseJson.has("errorMessage")) {
            logger.error("Received unexpected error when fetching UUID for player $playerName: ${responseJson.get("errorMessage").asString}")
            return null
        }
        val uuidStringWithoutDashes = responseJson.get("id").asString
        val mostSignificant =
            uuidStringWithoutDashes.substring(0, uuidStringWithoutDashes.length / 2).toULong(16).toLong()
        val leastSignificant =
            uuidStringWithoutDashes.substring(uuidStringWithoutDashes.length / 2).toULong(16).toLong()
        return UUID(mostSignificant, leastSignificant)
    } catch(e: Exception) {
        logger.error("Encountered unexpected error when fetching UUID for player $playerName", e)
        return null
    }
}