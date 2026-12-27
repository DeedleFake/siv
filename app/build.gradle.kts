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
import java.io.File
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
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
    abstract val ndkDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputJniLibsDir: DirectoryProperty

    @TaskAction
    fun build() {
        val ndk = ndkDir.get().asFile
        val prebuiltDir = File(ndk, "toolchains/llvm/prebuilt")
        val hostBin = prebuiltDir.listFiles()?.firstOrNull { it.isDirectory }?.let { File(it, "bin") }
            ?: error("Could not locate NDK LLVM prebuilt toolchain under $prebuiltDir")
        val jxlDir = manifestDir.get().asFile
        val outRoot = outputJniLibsDir.get().asFile

        val targets = listOf(
            "arm64-v8a" to "aarch64-linux-android",
            "x86_64" to "x86_64-linux-android",
        )
        for ((abi, triple) in targets) {
            val linker = findNdkClang(hostBin, triple)
            val envPrefix = triple.uppercase().replace('-', '_')
            execOps.exec {
                workingDir = jxlDir
                commandLine("cargo", "build", "--release", "--locked", "--target", triple)
                environment("CARGO_TARGET_${envPrefix}_LINKER", linker.absolutePath)
                environment("CARGO_TARGET_${envPrefix}_RUSTFLAGS", "-C link-arg=-Wl,-z,max-page-size=16384")
            }
            val built = File(jxlDir, "target/$triple/release/libsiv_jxl.so")
            val destDir = File(outRoot, abi).apply { mkdirs() }
            built.copyTo(File(destDir, "libsiv_jxl.so"), overwrite = true)
        }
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
        val jxlDir = manifestDir.get().asFile
        execOps.exec {
            workingDir = jxlDir
            commandLine("cargo", "build", "--release", "--locked")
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
    ndkDir.set(androidComponents.sdkComponents.ndkDirectory)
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
    ndkVersion = "29.0.14206865"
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