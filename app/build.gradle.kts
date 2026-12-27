import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import java.io.ByteArrayOutputStream
import java.io.File
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

object CargoToolchain {
    fun resolve(): Pair<File, String> {
        val isWindows = System.getProperty("os.name").lowercase().contains("win")
        val exeName = if (isWindows) "cargo.exe" else "cargo"
        val pathEnv = System.getenv("PATH").orEmpty()
        val pathDirs = pathEnv.split(File.pathSeparatorChar).filter { it.isNotBlank() }.map(::File)
        val extraDirs = buildList {
            System.getenv("CARGO_HOME")?.takeIf { it.isNotBlank() }?.let { add(File(it, "bin")) }
            System.getProperty("user.home")?.takeIf { it.isNotBlank() }?.let { add(File(it, ".cargo/bin")) }
        }
        val cargo = (pathDirs + extraDirs)
            .map { File(it, exeName) }
            .firstOrNull { it.isFile && it.canExecute() }
            ?: error(
                "Could not find '$exeName' in PATH or ~/.cargo/bin. " +
                    "Install Rust (https://rustup.rs) and add the Android targets: " +
                    "rustup target add aarch64-linux-android x86_64-linux-android",
            )
        val cargoBin = cargo.parentFile.absolutePath
        val mergedPath = if (pathDirs.any { it.absolutePath == cargoBin }) {
            pathEnv
        } else if (pathEnv.isBlank()) {
            cargoBin
        } else {
            "$cargoBin${File.pathSeparator}$pathEnv"
        }
        return cargo to mergedPath
    }
}

abstract class BuildJxlAndroidTask : DefaultTask() {
    @get:Inject abstract val execOps: ExecOperations

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val crateSrcDir: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val cargoToml: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val cargoLock: RegularFileProperty

    @get:Internal
    abstract val manifestDir: DirectoryProperty

    @get:Internal
    abstract val sdkDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputJniLibsDir: DirectoryProperty

    @TaskAction
    fun build() {
        val ndk = findNdkDir(sdkDir.get().asFile)
        val prebuiltDir = File(ndk, "toolchains/llvm/prebuilt")
        val hostBin = prebuiltDir.listFiles()?.firstOrNull { it.isDirectory }?.let { File(it, "bin") }
            ?: error("Could not locate NDK LLVM prebuilt toolchain under $prebuiltDir")
        val (cargo, mergedPath) = CargoToolchain.resolve()
        val jxlDir = manifestDir.get().asFile
        val outRoot = outputJniLibsDir.get().asFile

        val targets = listOf(
            "arm64-v8a" to "aarch64-linux-android",
            "x86_64" to "x86_64-linux-android",
        )
        checkRustTargetsInstalled(cargo.parentFile, mergedPath, targets.map { it.second })

        for ((abi, triple) in targets) {
            val linker = findNdkClang(hostBin, triple)
            val envPrefix = triple.uppercase().replace('-', '_')
            execOps.exec {
                workingDir = jxlDir
                commandLine(cargo.absolutePath, "build", "--release", "--locked", "--target", triple)
                environment("PATH", mergedPath)
                environment("CARGO_TARGET_${envPrefix}_LINKER", linker.absolutePath)
                environment("CARGO_TARGET_${envPrefix}_RUSTFLAGS", "-C link-arg=-Wl,-z,max-page-size=16384")
            }
            val built = File(jxlDir, "target/$triple/release/libsiv_jxl.so")
            val destDir = File(outRoot, abi).apply { mkdirs() }
            built.copyTo(File(destDir, "libsiv_jxl.so"), overwrite = true)
        }
    }

    private fun checkRustTargetsInstalled(cargoBinDir: File, mergedPath: String, required: List<String>) {
        val isWindows = System.getProperty("os.name").lowercase().contains("win")
        val rustup = File(cargoBinDir, if (isWindows) "rustup.exe" else "rustup")
        if (!rustup.isFile || !rustup.canExecute()) return
        val out = ByteArrayOutputStream()
        val res = execOps.exec {
            commandLine(rustup.absolutePath, "target", "list", "--installed")
            environment("PATH", mergedPath)
            standardOutput = out
            isIgnoreExitValue = true
        }
        if (res.exitValue != 0) return
        val installed = out.toString().lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val missing = required.filterNot { it in installed }
        if (missing.isNotEmpty()) {
            error(
                "Missing Rust Android target(s): ${missing.joinToString(", ")}. " +
                    "Install them with: rustup target add ${missing.joinToString(" ")}",
            )
        }
    }

    private fun findNdkDir(sdk: File): File {
        fun isValidNdk(dir: File): Boolean = File(dir, "toolchains/llvm/prebuilt").isDirectory

        for (envVar in listOf("ANDROID_NDK_HOME", "ANDROID_NDK_ROOT")) {
            val envPath = System.getenv(envVar)?.takeIf { it.isNotBlank() } ?: continue
            val candidate = File(envPath)
            if (isValidNdk(candidate)) return candidate
        }

        val ndkParent = File(sdk, "ndk")
        val sideBySide = ndkParent.listFiles()
            ?.filter { it.isDirectory && isValidNdk(it) }
            ?.maxWithOrNull(compareBy(::parseVersionKey))
        if (sideBySide != null) return sideBySide

        val legacyBundle = File(sdk, "ndk-bundle")
        if (isValidNdk(legacyBundle)) return legacyBundle

        error(
            "Android NDK is not installed under $ndkParent. " +
                "In Android Studio, open Settings -> Languages & Frameworks -> Android SDK -> SDK Tools, " +
                "install \"NDK (Side by side)\", and sync/rebuild (or run: sdkmanager \"ndk;29.0.14206865\").",
        )
    }

    private fun parseVersionKey(dir: File): String =
        dir.name.split('.').joinToString(".") { part ->
            part.toIntOrNull()?.toString()?.padStart(10, '0') ?: part
        }

    private fun findNdkClang(binDir: File, triple: String): File {
        val isWindows = System.getProperty("os.name").lowercase().contains("win")
        val suffix = if (isWindows) "-clang.cmd" else "-clang"
        val regex = Regex("^${Regex.escape(triple)}(\\d+)${Regex.escape(suffix)}$")
        return binDir.listFiles()
            ?.mapNotNull { f ->
                val m = regex.matchEntire(f.name) ?: return@mapNotNull null
                val api = m.groupValues[1].toIntOrNull() ?: return@mapNotNull null
                if (api <= 36) api to f else null
            }
            ?.maxByOrNull { it.first }
            ?.second
            ?: error("Could not find $triple*$suffix in $binDir")
    }
}

abstract class BuildJxlHostTask : DefaultTask() {
    @get:Inject abstract val execOps: ExecOperations

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val crateSrcDir: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val cargoToml: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val cargoLock: RegularFileProperty

    @get:Internal
    abstract val manifestDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputHostLibDir: DirectoryProperty

    @TaskAction
    fun build() {
        val (cargo, mergedPath) = CargoToolchain.resolve()
        val jxlDir = manifestDir.get().asFile
        execOps.exec {
            workingDir = jxlDir
            commandLine(cargo.absolutePath, "build", "--release", "--locked")
            environment("PATH", mergedPath)
        }
        val outDir = outputHostLibDir.get().asFile.apply { mkdirs() }
        val libName = System.mapLibraryName("siv_jxl")
        val built = File(jxlDir, "target/release/$libName")
        built.copyTo(File(outDir, libName), overwrite = true)
    }
}

val jxlCrateDir = rootProject.layout.projectDirectory.dir("jxl")
val jxlHostLibDir = layout.buildDirectory.dir("generated/jxlHostLib")

val buildJxlAndroid = tasks.register<BuildJxlAndroidTask>("buildJxlAndroid") {
    crateSrcDir.set(jxlCrateDir.dir("src"))
    cargoToml.set(jxlCrateDir.file("Cargo.toml"))
    cargoLock.set(jxlCrateDir.file("Cargo.lock"))
    manifestDir.set(jxlCrateDir)
    sdkDir.set(androidComponents.sdkComponents.sdkDirectory)
    outputJniLibsDir.set(layout.buildDirectory.dir("generated/jxlJniLibs"))
}

val buildJxlHost = tasks.register<BuildJxlHostTask>("buildJxlHost") {
    crateSrcDir.set(jxlCrateDir.dir("src"))
    cargoToml.set(jxlCrateDir.file("Cargo.toml"))
    cargoLock.set(jxlCrateDir.file("Cargo.lock"))
    manifestDir.set(jxlCrateDir)
    outputHostLibDir.set(jxlHostLibDir)
}

android {
    namespace = "dev.deedles.simpleimageviewer"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "dev.deedles.simpleimageviewer"
        minSdk = 36
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    buildFeatures { compose = true }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED")
        }
    }
}

androidComponents {
    onVariants { variant ->
        variant.sources.jniLibs?.addGeneratedSourceDirectory(
            buildJxlAndroid,
            BuildJxlAndroidTask::outputJniLibsDir,
        )
    }
}

tasks.withType<Test>().configureEach {
    dependsOn(buildJxlHost)
    val hostDir = jxlHostLibDir.get().asFile.absolutePath
    val existing = System.getProperty("java.library.path")
    val libPath = if (existing.isNullOrEmpty()) hostDir else "$hostDir${File.pathSeparator}$existing"
    jvmArgs("-Djava.library.path=$libPath")
}

kotlin { jvmToolchain(21) }

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.activity.compose)
    implementation(libs.coil.kt.compose)
    implementation(libs.coil.gif)
    implementation(libs.coil.svg)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}