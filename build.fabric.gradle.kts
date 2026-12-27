plugins {
    id("dev.kikugie.loom-back-compat")
}

// DO NOT set group = ...!
version = "${property("mod.version")}+${sc.current.version}"
base.archivesName = "${property("mod.id") as String}-fabric"

val requiredJava: JavaVersion = when {
    sc.current.parsed >= "26.1" -> JavaVersion.VERSION_25
    else -> JavaVersion.VERSION_21
}

repositories {
    fun strictMaven(url: String, alias: String, vararg groups: String) = exclusiveContent {
        forRepository { maven(url) { name = alias } }
        filter { groups.forEach(::includeGroup) }
    }
    strictMaven("https://api.modrinth.com/maven", "Modrinth", "maven.modrinth")
    strictMaven("https://maven.neoforged.net/releases", "NeoForged", "net.neoforged")
}

dependencies {
    minecraft("com.mojang:minecraft:${sc.current.version}")
    // Mojang mappings on obfuscated versions; a no-op on 26.1+
    loomx.applyMojangMappings()

    modImplementation("net.fabricmc:fabric-loader:${property("deps.fabric_loader")}")
    if (sc.current.version == "1.21.1") modCompileOnly("maven.modrinth:iris:zsoi0dso") // 1.8.8; optional at run time
    // -Pwith=<names> adds other mods to the benchmark; iris brings its own Sodium
    if (sc.current.version == "1.21.1") {
        val with = (findProperty("with") as String?).orEmpty().split(",")
        if (with.any { it.isNotEmpty() }) modLocalRuntime("net.fabricmc.fabric-api:fabric-api:0.116.17+1.21.1")
        if ("iris" in with) {
            modLocalRuntime("maven.modrinth:sodium:u1OEbNKx") // 0.6.13
            modLocalRuntime("maven.modrinth:iris:zsoi0dso") // 1.8.8
            // Bundled in the Iris jar, but not picked up in dev
            localRuntime("org.anarres:jcpp:1.4.14")
            localRuntime("io.github.douira:glsl-transformer:2.0.1")
            localRuntime("org.antlr:antlr4-runtime:4.13.1")
        } else if ("sodium" in with) {
            modLocalRuntime("maven.modrinth:sodium:SMxNOGZ6") // 0.8.13
        }
        if ("fastitems" in with) {
            modLocalRuntime("maven.modrinth:fast-items:wT6midDM") // 1.1.0
            modLocalRuntime("maven.modrinth:midnightlib:JMnltNRl")
        }
        if ("immediatelyfast" in with) modLocalRuntime("maven.modrinth:immediatelyfast:aLnBqxFW") // 1.6.15
        if ("accelerated" in with) {
            modLocalRuntime("maven.modrinth:accrelatedrendering-refabricated:1OCl8RMb") // 1.0.11
            modLocalRuntime("maven.modrinth:forge-config-api-port:N5qzq0XV")
            localRuntime("com.electronwill.night-config:toml:3.8.3") // bundled in it, but not picked up in dev
            localRuntime("net.neoforged:bus:8.0.5")
        }
    }
}

loom {
    fabricModJsonPath = rootProject.file("src/main/resources/fabric.mod.json")

    decompilerOptions.named("vineflower") {
        options.put("mark-corresponding-synthetics", "1")
    }

    runConfigs.all {
        preferGradleTask = true
        generateRunConfig = true
        runDirectory = rootProject.file(findProperty("dir") ?: "run")
        (findProperty("bench") as String?)?.let {
            vmArg("-Dbetter2d.bench=$it")
            vmArg("-Xmx4G")
            (findProperty("jvm") as String?)?.split(" ")?.forEach { arg -> vmArg(arg) }
            programArgs("--width", "1920", "--height", "1080")
        }
    }
}

java {
    withSourcesJar()
    targetCompatibility = requiredJava
    sourceCompatibility = requiredJava

    toolchain {
        vendor = JvmVendorSpec.ADOPTIUM
        languageVersion = JavaLanguageVersion.of(requiredJava.majorVersion)
    }
}

tasks {
    processResources {
        fun MutableMap<String, String>.register(key: String, value: String) {
            inputs.property(key, value)
            set(key, value)
        }

        val props = buildMap {
            register("id", sc.properties["mod.id"])
            register("name", sc.properties["mod.name"])
            register("version", sc.properties["mod.version"])
            register("authors", sc.properties["mod.authors"])
            register("description", sc.properties["mod.description"])
            register("minecraft", sc.properties["mod.mc_compat"])
            register("loader", Regex("\\d+\\.\\d+").find(sc.properties.get<String>("deps.fabric_loader"))!!.value)
        }

        filesMatching("fabric.mod.json") { expand(props) }

        val mixinJava = "JAVA_${requiredJava.majorVersion}"
        filesMatching("*.mixins.json") { expand("java" to mixinJava) }

        exclude("META-INF/neoforge.mods.toml", "data/*/neoforge/**")
    }

    withType<Jar> {
        if (!project.hasProperty("harness")) exclude("org/texboobcat/better2d/dev/**", "org/texboobcat/better2d/mixin/dev/**")
        val name = project.property("mod.id")
        inputs.property("mod_id", name)
        from("../../LICENSE.txt") { rename { "LICENSE-$name" } }
    }

    register<Copy>("buildAndCollect") {
        group = "build"
        description = "Builds mod jars and copies results to `build/libs/{mod version}/`"

        inputs.property("version", project.property("mod.version"))
        from(loomx.modJar.flatMap { it.archiveFile }, loomx.modSourcesJar.flatMap { it.archiveFile })
        into(rootProject.layout.buildDirectory.file("libs/${project.property("mod.version")}"))
    }
}

// Runs the remapped jar like a launcher would: -Pharness -Pbench=<scene> -Pdir=run/prod, with other mods in <dir>/mods
(project.findProperty("dir") as String?)?.let { dir ->
    tasks.register<net.fabricmc.loom.task.prod.ClientProductionRunTask>("productionClient") {
        mods.from(loomx.modJar)
        runDir = rootProject.file(dir)
        (project.findProperty("jvm") as String?)?.split(" ")?.forEach { jvmArgs.add(it) }
        (project.findProperty("bench") as String?)?.let { jvmArgs.add("-Dbetter2d.bench=$it") }
        (project.findProperty("world") as String?)?.let { programArgs.addAll("--quickPlaySingleplayer", it) }
        programArgs.addAll("--width", "1920", "--height", "1080")
    }
}
