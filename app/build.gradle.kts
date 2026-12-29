import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// ---- Stockfish 19: pinned sources and network, downloaded once at build time ----

val stockfishCommit = "edb0d9db6731067ec50ce619ff372b463bc4dd5d" // tag sf_19
val nnueName = "nn-1a298aa575a0.nnue" // the name is the start of the file's SHA-256
val thirdParty: File = rootProject.file("third_party")
val stockfishDir = File(thirdParty, "Stockfish-$stockfishCommit")
val engineAssets = File(thirdParty, "assets")
val engineLibs: File = layout.buildDirectory.dir("engineLibs").get().asFile

fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(1 shl 16)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

fun download(target: File, vararg urls: String) {
    target.parentFile.mkdirs()
    val part = File(target.path + ".part")
    var failure: Exception? = null
    for (url in urls) {
        try {
            logger.lifecycle("Downloading $url")
            uri(url).toURL().openStream().use { input -> part.outputStream().use { input.copyTo(it) } }
            check(part.renameTo(target)) { "Cannot rename $part" }
            return
        } catch (e: Exception) {
            failure = e
        }
    }
    throw GradleException("Could not download ${target.name}: ${failure?.message}", failure)
}

if (!File(stockfishDir, "src/main.cpp").exists()) {
    val zip = File(thirdParty, "stockfish.zip")
    zip.delete()
    download(zip, "https://github.com/official-stockfish/Stockfish/archive/$stockfishCommit.zip")
    copy {
        from(zipTree(zip))
        into(thirdParty)
    }
    zip.delete()
}

val nnueFile = File(engineAssets, nnueName)
if (!nnueFile.exists()) {
    download(
        nnueFile,
        "https://tests.stockfishchess.org/api/nn/$nnueName",
        "https://github.com/official-stockfish/networks/raw/master/$nnueName",
    )
    val actual = sha256(nnueFile)
    if (!actual.startsWith(nnueName.removePrefix("nn-").removeSuffix(".nnue"))) {
        nnueFile.delete()
        throw GradleException("Checksum mismatch for $nnueName (got $actual). Please build again.")
    }
}

android {
    namespace = "com.chesshelper.overlay"
    compileSdk = 34
    ndkVersion = "27.2.12479018" // keep in step with requiredNdk below

    defaultConfig {
        applicationId = "com.chesshelper.overlay"
        minSdk = 26
        targetSdk = 33 // Android 13
        versionCode = 1
        versionName = "1.0"
        buildConfigField("String", "NNUE_NAME", "\"$nnueName\"")
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }

    buildFeatures { buildConfig = true }

    sourceSets["main"].assets.srcDir(engineAssets)
    sourceSets["main"].jniLibs.srcDir(engineLibs)

    // The engine is executed as a process, so it must be extracted on install.
    packaging { jniLibs { useLegacyPackaging = true } }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

// ---- Compile Stockfish with the NDK into lib*.so executables ----

class Engine(val abi: String, val name: String, val target: String, val flags: List<String>)

val engines = listOf(
    Engine("arm64-v8a", "stockfish", "aarch64-linux-android26",
        listOf("-DIS_64BIT", "-DUSE_POPCNT", "-DUSE_NEON=8", "-DARCH=armv8")),
    Engine("arm64-v8a", "stockfish_dotprod", "aarch64-linux-android26",
        listOf("-DIS_64BIT", "-DUSE_POPCNT", "-DUSE_NEON=8", "-DUSE_NEON_DOTPROD",
            "-march=armv8.2-a+dotprod", "-DARCH=armv8-dotprod")),
    Engine("armeabi-v7a", "stockfish", "armv7a-linux-androideabi26",
        listOf("-DUSE_POPCNT", "-DUSE_NEON=7", "-mfpu=neon", "-DARCH=armv7-neon", "-latomic")),
    Engine("x86_64", "stockfish", "x86_64-linux-android26",
        listOf("-DIS_64BIT", "-DUSE_POPCNT", "-DUSE_SSE2", "-DUSE_SSSE3", "-DUSE_SSE41",
            "-msse4.1", "-mpopcnt", "-DARCH=x86-64-sse41-popcnt")),
)

val osName = System.getProperty("os.name").lowercase()
val hostTag = when {
    osName.startsWith("windows") -> "windows-x86_64"
    osName.startsWith("mac") -> "darwin-x86_64"
    else -> "linux-x86_64"
}
val clangName = if (osName.startsWith("windows")) "clang++.exe" else "clang++"
// AGP's ndkDirectory provider is empty without an externalNativeBuild, so use the SDK's side-by-side folder.
val sdkDir = androidComponents.sdkComponents.sdkDirectory
val requiredNdk = "27.2.12479018"

val engineTasks = engines.map { engine ->
    tasks.register<Exec>("compile_${engine.name}_${engine.abi}") {
        val sourceRoot = File(stockfishDir, "src")
        val sources = fileTree(sourceRoot) {
            include("*.cpp", "syzygy/*.cpp", "nnue/*.cpp", "nnue/features/*.cpp")
        }
        val output = File(engineLibs, "${engine.abi}/lib${engine.name}.so")
        inputs.files(sources)
        inputs.property("flags", engine.flags)
        outputs.file(output)
        workingDir = sourceRoot
        doFirst {
            output.parentFile.mkdirs()
            val clang = sdkDir.get().asFile.resolve("ndk/$requiredNdk/toolchains/llvm/prebuilt/$hostTag/bin/$clangName")
            if (!clang.exists()) throw GradleException("Install NDK $requiredNdk in the SDK Manager (missing $clang)")
            val files = sources.files.map { it.relativeTo(sourceRoot).invariantSeparatorsPath }.sorted()
            commandLine(
                listOf(clang.absolutePath, "--target=${engine.target}", "-std=c++17", "-O3",
                    "-fno-exceptions", "-funroll-loops", "-DNDEBUG", "-DNNUE_EMBEDDING_OFF",
                    "-fPIE", "-pie", "-static-libstdc++", "-Wl,-z,max-page-size=16384") +
                    files + engine.flags + listOf("-o", output.absolutePath)
            )
        }
    }
}

tasks.named("preBuild") { dependsOn(engineTasks) }
