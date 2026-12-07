// SOS GSG MP: Region rework, the compat mod (docs/decisions/0013-region-rework-compat.md).
//
// Its own build, run from the repository root: gradlew.bat -p compat/region-rework build. It needs SOS_GAME_DIR
// (the pinned game), SOSDET built (SOSDET_DIR, default ../SOSDET next to this repository) and SOS GSG MP built
// (gradlew.bat assemble at the repository root). Output: build/mod/SOSGSGMP-RR, a mod listed first, before SOSDET
// and SOS GSG MP. Its jar holds Region rework (vendored, pinned) merged with SOSDET's and SOS GSG MP's changes:
//   1. mergeGameFiles: each game class Region rework replaces = vanilla + SOSDET's or SOS GSG MP's patch (ours)
//      merged with vanilla + Region rework's patch (theirs), then the compat's own patch; fails on any conflict left.
//   2. compileJava (javac): the compat's own plain code (src/main); compileMerged (ECJ): the merged game classes, Region
//      rework's code with the compat's patches, and the compat's code that uses them (src/rr: commands, crossing, section).
//   3. apiNeeds: what the compat uses of SOSDET and SOS GSG MP, and pinMerged: the SHA-256 of the shared classes in their
//      jars, both checked at start (sosgsgmp.rr.RrStartup); keptMembers: what SOSDET and SOS GSG MP use of the classes
//      the compat replaces is still there.
//   4. scriptJar + checkJar, buildData (Region rework's data, its changes to vanilla's data rebuilt), assembleMod.
// Never copies game files into the repository: game classes and data only as patches against vanilla.

import java.io.PrintWriter
import java.io.StringWriter
import java.net.URLClassLoader
import java.security.MessageDigest

plugins {
    java
}

version = "0.71.44.18-1"

repositories {
    mavenCentral()
}

val tool: SourceSet by sourceSets.creating {
    java.setSrcDirs(listOf("src/tool/java"))
}

sourceSets {
    main { java.setSrcDirs(listOf("src/main/java")) }
    test {
        java.setSrcDirs(listOf("src/test/java"))
        resources.setSrcDirs(listOf("src/test/resources"))
        compileClasspath += tool.output
        runtimeClasspath += tool.output
    }
}

// The PinMerged tool records the merged classes with the start-up check's own MergedPins (plain Java, in src/main).
tool.compileClasspath += sourceSets.main.get().output
tool.runtimeClasspath += sourceSets.main.get().output

// ---------------------------------------------------------------- inputs: the game, SOSDET, SOS GSG MP

/** SHA-256 of SongsOfSyx.jar, V71 build 71.44 (the root build pins the same). */
val pinnedGameJarSha256 = "fe0137c05408e5ee9e31f06fc44fe37a5d4372d9c985b280f0852d1347c0224b"

fun gameDir(): File = file(providers.environmentVariable("SOS_GAME_DIR").orNull
    ?: throw GradleException("SOSGSGMP-RR: set SOS_GAME_DIR to the Songs of Syx folder (the one that holds SongsOfSyx.jar)"))

fun gameJar(): File = gameDir().resolve("SongsOfSyx.jar")
fun gameSources(): File = gameDir().resolve("info/SongsOfSyx-sources")
fun gameData(): File = gameDir().resolve("base/data.zip")

fun sosdetDir(): File = providers.environmentVariable("SOSDET_DIR").orNull?.let { file(it) } ?: rootDir.resolve("../../../SOSDET")
fun engineJar(): File = sosdetDir().resolve("build/mod/SOSDET/V71/script/SOSDET.jar")
fun enginePatches(): File = sosdetDir().resolve("patches")

val repoDir: File = rootDir.resolve("../..")
fun modJar(): File = repoDir.resolve("build/mod/SOSGSGMP/V71/script/SOSGSGMP.jar")
fun modPatches(): File = repoDir.resolve("mod/patches")

val verifyInputs by tasks.registering {
    group = "verification"
    description = "Checks the pinned game build and that the SOSDET and SOS GSG MP jars and patches are there."
    doLast {
        val jar = gameJar()
        if (!jar.isFile) throw GradleException("SOSGSGMP-RR: no SongsOfSyx.jar in $jar")
        val sha = MessageDigest.getInstance("SHA-256").digest(jar.readBytes()).joinToString("") { "%02x".format(it) }
        if (sha != pinnedGameJarSha256) throw GradleException("SOSGSGMP-RR: $jar is not Songs of Syx V71 build 71.44 (SHA-256 $sha)")
        if (!engineJar().isFile) throw GradleException("SOSGSGMP-RR: no SOSDET jar at ${engineJar()}; build SOSDET (gradlew.bat assemble there), or set SOSDET_DIR")
        if (!enginePatches().isDirectory) throw GradleException("SOSGSGMP-RR: no SOSDET patches at ${enginePatches()}")
        if (!modJar().isFile) throw GradleException("SOSGSGMP-RR: no SOS GSG MP jar at ${modJar()}; run gradlew.bat assemble at the repository root first")
    }
}

val ecjTool: Configuration by configurations.creating

dependencies {
    ecjTool("org.eclipse.jdt:ecj:3.40.0")
    compileOnly(files({ gameJar() }))
    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(21)
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Werror"))
}

tasks.compileJava {
    dependsOn(verifyInputs)
}

// ---------------------------------------------------------------- 1. the merge

val mergeDir = layout.buildDirectory.dir("rr-merge")

val mergeGameFiles by tasks.registering(JavaExec::class) {
    description = "Merges the game classes Region rework replaces with SOSDET's and SOS GSG MP's changes (build/rr-merge)."
    dependsOn(verifyInputs)
    classpath = tool.runtimeClasspath
    mainClass.set("sosgsgmp.rr.tools.Merge")
    inputs.dir("rr-patches/java")
    inputs.dir("vendor/java")
    inputs.files(fileTree("compat-patches"))
    inputs.files(fileTree(enginePatches()) { include("*.patch") }, fileTree(modPatches()) { include("*.patch") })
    outputs.dir(mergeDir)
    argumentProviders.add(CommandLineArgumentProvider {
        listOf(gameSources().absolutePath, enginePatches().absolutePath, modPatches().absolutePath,
            projectDir.absolutePath, mergeDir.get().asFile.absolutePath)
    })
}

// ---------------------------------------------------------------- 2. the merged game classes and Region rework's code

/** ECJ 3.40.0 with the flags the engine and the root build use for game source, run inside the build JVM. */
fun ecj(release: String, classpath: List<File>, sources: List<File>, dest: File) {
    dest.mkdirs()
    val args = listOf("--release", release, "-g", "-preserveAllLocals", "-encoding", "UTF-8", "-nowarn", "-proc:none",
        "-cp", classpath.joinToString(File.pathSeparator) { it.absolutePath }, "-d", dest.absolutePath) +
        sources.map { it.absolutePath }
    val log = StringWriter()
    URLClassLoader(ecjTool.files.map { it.toURI().toURL() }.toTypedArray(), ClassLoader.getPlatformClassLoader()).use { loader ->
        val compiler = loader.loadClass("org.eclipse.jdt.core.compiler.batch.BatchCompiler")
        val progress = loader.loadClass("org.eclipse.jdt.core.compiler.CompilationProgress")
        val compile = compiler.getMethod("compile", Array<String>::class.java, PrintWriter::class.java, PrintWriter::class.java, progress)
        val out = PrintWriter(log)
        val ok = compile.invoke(null, args.toTypedArray(), out, out, null) as Boolean
        out.flush()
        if (!ok) throw GradleException("SOSGSGMP-RR: ECJ failed at --release $release:\n$log")
    }
}

/** The release level of the merged game classes and Region rework's code (ADR 0013): the game's own 16 does not compile Region rework's code. */
val mergedRelease = "16"
val mergedClassesDir = layout.buildDirectory.dir("classes/merged")
val gameSourcesList = layout.buildDirectory.file("rr-merge-lists/game-sources.txt")

val compileMerged by tasks.registering {
    description = "Compiles the merged game classes, Region rework's code and the compat's code that uses them (src/rr) with ECJ, against the compat, SOSDET, SOS GSG MP and the game."
    dependsOn(mergeGameFiles, tasks.compileJava)
    inputs.dir(mergeDir)
    inputs.files(fileTree("src/rr/java"))
    inputs.files(sourceSets.main.get().output.classesDirs)
    outputs.dir(mergedClassesDir)
    outputs.file(gameSourcesList)
    doLast {
        val out = mergedClassesDir.get().asFile
        out.deleteRecursively()
        val merged = mergeDir.get().asFile.resolve("src")
        // Region rework's own code with the compat's patches (the merge writes it), then the compat's code that uses it
        val vendor = mergeDir.get().asFile.resolve("vendor")
        val rr = file("src/rr/java")
        val sources = merged.walkTopDown().filter { it.isFile && it.name.endsWith(".java") }.toList() +
            vendor.walkTopDown().filter { it.isFile && it.name.endsWith(".java") }.toList() +
            rr.walkTopDown().filter { it.isFile && it.name.endsWith(".java") }.toList()
        // SOSDET first: its patched game classes carry the members the merged classes call; then SOS GSG MP, then the game.
        ecj(mergedRelease, sourceSets.main.get().output.classesDirs.files.toList() + engineJar() + modJar() + gameJar(), sources, out)
        // The game-package classes the jar may hold, as source paths. A vendored file's class is where its package line
        // puts it: Region rework keeps UIAdminPanel (package view.world.ui.panels) in world/region/updating.
        val packageLine = Regex("^\\s*package\\s+([\\w.]+)\\s*;", RegexOption.MULTILINE)
        val gamePackageSources = merged.walkTopDown().filter { it.isFile }.map { it.relativeTo(merged).invariantSeparatorsPath } +
            vendor.walkTopDown().filter { it.isFile && !it.relativeTo(vendor).invariantSeparatorsPath.startsWith("prplegoo/") }.map {
                val pkg = packageLine.find(it.readText())?.groupValues?.get(1) ?: throw GradleException("SOSGSGMP-RR: no package line in $it")
                pkg.replace('.', '/') + "/" + it.name
            }
        gameSourcesList.get().asFile.apply { parentFile.mkdirs() }.writeText(gamePackageSources.sorted().joinToString("\n") + "\n")
    }
}

// ---------------------------------------------------------------- 3. what the compat needs of SOSDET and SOS GSG MP

val needsFile = layout.buildDirectory.file("rr-needs/sosgsgmp/rr/needs.txt")

val apiNeeds by tasks.registering(JavaExec::class) {
    description = "Lists what the compat's classes use of SOSDET and SOS GSG MP (checked at start by RrStartup)."
    dependsOn(compileMerged)
    classpath = tool.runtimeClasspath
    mainClass.set("sosgsgmp.rr.tools.ApiNeeds")
    inputs.dir(mergedClassesDir)
    inputs.files(sourceSets.main.get().output.classesDirs)
    outputs.file(needsFile)
    argumentProviders.add(CommandLineArgumentProvider {
        listOf(needsFile.get().asFile.absolutePath, engineJar().absolutePath, modJar().absolutePath, mergedClassesDir.get().asFile.absolutePath) +
            sourceSets.main.get().output.classesDirs.files.map { it.absolutePath }
    })
}

val pinsFile = layout.buildDirectory.file("rr-pins/sosgsgmp/rr/merged.txt")

val pinMerged by tasks.registering(JavaExec::class) {
    description = "Records the SHA-256 of the shared classes' files in the SOSDET and SOS GSG MP jars the merge was built with (checked at start by RrStartup)."
    dependsOn(mergeGameFiles)
    classpath = tool.runtimeClasspath
    mainClass.set("sosgsgmp.rr.tools.PinMerged")
    inputs.dir(mergeDir)
    inputs.files({ engineJar() }, { modJar() })
    outputs.file(pinsFile)
    argumentProviders.add(CommandLineArgumentProvider {
        listOf(pinsFile.get().asFile.absolutePath, mergeDir.get().asFile.resolve("shared.txt").absolutePath,
            enginePatches().absolutePath, engineJar().absolutePath, modPatches().absolutePath, modJar().absolutePath)
    })
}

val keptMembers by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Checks the merged classes still have every member and named class SOSDET's and SOS GSG MP's other classes use."
    dependsOn(compileMerged)
    classpath = tool.runtimeClasspath
    mainClass.set("sosgsgmp.rr.tools.KeptMembers")
    argumentProviders.add(CommandLineArgumentProvider {
        listOf(mergedClassesDir.get().asFile.absolutePath, engineJar().absolutePath, modJar().absolutePath, gameJar().absolutePath)
    })
}

// ---------------------------------------------------------------- 4. the jar, the data, the mod folder

// The java plugin's jar task takes the compiled classes in no fixed order; this one puts the start-up check first.
tasks.jar {
    enabled = false
}

val scriptJar by tasks.registering(Jar::class) {
    description = "The compat's script jar: its start-up check first, then its own classes, Region rework's and the merged game classes."
    dependsOn(compileMerged, apiNeeds, pinMerged)
    archiveFileName.set("SOSGSGMP-RR.jar")
    destinationDirectory.set(layout.buildDirectory.dir("libs"))
    // The start-up check must be the jar's first class: the game initialises a script jar's classes in jar order.
    // Every source is a child spec (a block after from), and child specs are written in this order.
    from(sourceSets.main.get().output.classesDirs) { include("sosgsgmp/rr/RrStartup.class") }
    from(sourceSets.main.get().output.classesDirs) { exclude("sosgsgmp/rr/RrStartup.class") }
    from(mergedClassesDir) { include("**/*.class") }
    from(layout.buildDirectory.dir("rr-needs")) { include("**/*.txt") }
    from(layout.buildDirectory.dir("rr-pins")) { include("**/*.txt") }
    manifest {
        attributes("Implementation-Title" to "SOSGSGMP-RR", "Implementation-Version" to project.version)
    }
}

val checkJar by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Checks the compat jar holds only the compat's, Region rework's and the merged classes, its start-up check first."
    dependsOn(scriptJar)
    classpath = tool.runtimeClasspath
    mainClass.set("sosgsgmp.rr.tools.JarCheck")
    argumentProviders.add(CommandLineArgumentProvider {
        listOf(scriptJar.get().archiveFile.get().asFile.absolutePath, gameSourcesList.get().asFile.absolutePath)
    })
}

tasks.check {
    dependsOn(checkJar, keptMembers)
}

val builtData = layout.buildDirectory.dir("rr-data")

val buildData by tasks.registering(JavaExec::class) {
    description = "Rebuilds Region rework's changed copies of vanilla data files from the game's data.zip and rr-patches/data."
    dependsOn(verifyInputs)
    classpath = tool.runtimeClasspath
    mainClass.set("sosgsgmp.rr.tools.DataBuild")
    inputs.dir("rr-patches/data")
    outputs.dir(builtData)
    argumentProviders.add(CommandLineArgumentProvider {
        listOf(gameData().absolutePath, file("rr-patches/data").absolutePath, builtData.get().asFile.absolutePath)
    })
}

val modInfo by tasks.registering {
    description = "Writes the compat mod's _Info.txt."
    val file = layout.buildDirectory.file("mod-info/_Info.txt")
    val version = project.version.toString()
    inputs.property("version", version)
    outputs.file(file)
    doLast {
        file.get().asFile.writeText(
            """
            VERSION: "$version",
            GAME_VERSION_MAJOR: 71,
            GAME_VERSION_MINOR: 44,
            NAME: "SOS GSG MP: Region rework",
            DESC: "Region rework 0.71.44.18 by PrPleGoo (MIT licence), made to run with SOSDET and SOS GSG MP on game 71.44. List it first: SOS GSG MP: Region rework, then SOSDET, then SOS GSG MP. You don't need the Workshop Region rework.",
            AUTHOR: "FighterX2500, PrPleGoo",
            INFO: "https://github.com/FighterX2500/SOSGSGMP",
            """.trimIndent() + "\n")
    }
}

val modDir = layout.buildDirectory.dir("mod/SOSGSGMP-RR")

val assembleMod by tasks.registering(Sync::class) {
    group = "build"
    description = "Assembles the mod folder build/mod/SOSGSGMP-RR."
    // The jar's checks run before any mod folder is made, so assemble, installMod and a pack get them too (the
    // merged classes' pins come with scriptJar).
    dependsOn(checkJar, keptMembers)
    from(modInfo)
    from("vendor/LICENSE-RegionRework", "vendor/NOTICE")
    from(scriptJar) { into("V71/script") }
    from("vendor/data") { into("V71") }
    from(buildData) { into("V71") }
    duplicatesStrategy = DuplicatesStrategy.FAIL
    into(modDir)
}

tasks.assemble {
    dependsOn(assembleMod)
}

tasks.test {
    useJUnitPlatform()
}

// ---------------------------------------------------------------- dev install

fun gameDataDir(): File {
    val os = System.getProperty("os.name").uppercase()
    val home = file(System.getProperty("user.home"))
    return when {
        os.contains("MAC") || os.contains("DARWIN") -> home.resolve("Library/Application Support/songsofsyx")
        os.contains("WIN") -> file(providers.environmentVariable("APPDATA").orNull ?: throw GradleException("SOSGSGMP-RR: APPDATA is not set")).resolve("songsofsyx")
        os.contains("NUX") -> home.resolve(".local/share/songsofsyx")
        else -> throw GradleException("SOSGSGMP-RR: no game data folder known for ${System.getProperty("os.name")}")
    }
}

val installMod by tasks.registering(Sync::class) {
    group = "dev"
    description = "Copies the compat mod to the game's mods folder (mods/SOSGSGMP-RR). List it first in the launcher."
    from(assembleMod)
    into({ gameDataDir().resolve("mods/SOSGSGMP-RR") })
}

val uninstallMod by tasks.registering(Delete::class) {
    group = "dev"
    description = "Removes the compat mod from the game's mods folder."
    delete({ gameDataDir().resolve("mods/SOSGSGMP-RR") })
}
