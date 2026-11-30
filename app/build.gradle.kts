import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

val keystoreProps = Properties()
val keystorePropsFile = rootProject.file("keystore.properties")
if (keystorePropsFile.exists()) {
    keystorePropsFile.inputStream().use { keystoreProps.load(it) }
}

android {
    namespace = "com.recompress.bypass"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.recompress.bypass"
        minSdk = 26
        targetSdk = 35
        versionCode = 13100
        versionName = "1.3.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            // Hỗ trợ đầy đủ cả điện thoại 64-bit (arm64-v8a) và 32-bit (armeabi-v7a) trong 1 file APK duy nhất
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }
    ndkVersion = "27.2.12479018"

    buildFeatures {
        compose = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            // Tách 3 gói dữ liệu nặng (~110 MB) sang cơ chế tải Plugin theo nhu cầu (On-Demand),
            // giữ lại các binary thực thi gốc (.so ~4 MB) trong nativeLibraryDir để tuân thủ SELinux Android 10–16+
            excludes += setOf(
                "**/libpython.zip.so",
                "**/libffmpeg.zip.so",
                "**/libaria2c.zip.so"
            )
        }
    }

    signingConfigs {
        create("release") {
            val storeFilePath = keystoreProps.getProperty("storeFile")
                ?: System.getenv("RELEASE_STORE_FILE")
            val storePass = keystoreProps.getProperty("storePassword")
                ?: System.getenv("RELEASE_STORE_PASSWORD")
            val alias = keystoreProps.getProperty("keyAlias")
                ?: System.getenv("RELEASE_KEY_ALIAS")
            val keyPass = keystoreProps.getProperty("keyPassword")
                ?: System.getenv("RELEASE_KEY_PASSWORD")

            if (!storeFilePath.isNullOrBlank() && !storePass.isNullOrBlank() && !alias.isNullOrBlank() && !keyPass.isNullOrBlank()) {
                storeFile = rootProject.file(storeFilePath)
                storePassword = storePass
                keyAlias = alias
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            val releaseSigning = signingConfigs.getByName("release")
            signingConfig =
                if (releaseSigning.storeFile != null && releaseSigning.storeFile!!.exists()) {
                    releaseSigning
                } else {
                    signingConfigs.getByName("debug")
                }
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        disable += setOf(
            "OldTargetApi",
            "GradleDependency",
            "NewerVersionAvailable",
            "AndroidGradlePluginVersion",
            "UseTomlInstead",
            "ObsoleteSdkInt",
            "UnusedResources",
            "IconLauncherShape",
            "MonochromeLauncherIcon",
            "IconDuplicatesConfig",
            "IconLocation"
        )
    }
}

@Suppress("UseTomlInstead", "GradleDependency")
dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.media3:media3-transformer:1.5.1")
    implementation("androidx.media3:media3-effect:1.5.1")
    implementation("androidx.media3:media3-common:1.5.1")
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")
    implementation("io.github.junkfood02.youtubedl-android:aria2c:0.18.1")
    implementation(libs.androidx.core.ktx)
    testImplementation(libs.junit)
}

abstract class ExportApkTask : DefaultTask() {
    @get:InputDirectory
    abstract val apkSourceDir: DirectoryProperty

    @get:OutputDirectory
    abstract val destinationDir: DirectoryProperty

    @get:Input
    abstract val versionName: Property<String>

    @TaskAction
    fun export() {
        val destDir = destinationDir.get().asFile
        if (!destDir.exists()) destDir.mkdirs()

        val srcDir = apkSourceDir.get().asFile
        val ver = versionName.get()

        val debugDir = File(srcDir, "debug")
        if (debugDir.exists()) {
            val debugApk = File(debugDir, "app-debug.apk")
            if (debugApk.exists()) {
                val destDebug = File(destDir, "RecompressBypass-v${ver}-debug.apk")
                debugApk.copyTo(destDebug, overwrite = true)
                val sizeMb = ((destDebug.length() * 100L) / (1024L * 1024L)) / 100.0
                println("[RELEASE EXPORT] Copied ${debugApk.name} -> release/${destDebug.name} ($sizeMb MB)")
            }
            File(destDir, "RecompressBypass-v${ver}-arm64-v8a-debug.apk").takeIf { it.exists() }?.delete()
        }

        val relDir = File(srcDir, "release")
        if (relDir.exists()) {
            val releaseApk = File(relDir, "app-release.apk")
            if (releaseApk.exists()) {
                val destRelease = File(destDir, "RecompressBypass-v${ver}-release.apk")
                releaseApk.copyTo(destRelease, overwrite = true)
                val sizeMb = ((destRelease.length() * 100L) / (1024L * 1024L)) / 100.0
                println("[RELEASE EXPORT] Copied ${releaseApk.name} -> release/${destRelease.name} ($sizeMb MB)")
            }
            File(destDir, "RecompressBypass-v${ver}-arm64-v8a-release.apk").takeIf { it.exists() }?.delete()
        }
    }
}

tasks.register<ExportApkTask>("copyApksToRelease") {
    apkSourceDir.set(layout.buildDirectory.dir("outputs/apk"))
    destinationDir.set(rootProject.layout.projectDirectory.dir("release"))
    versionName.set(android.defaultConfig.versionName ?: "latest")
}

abstract class BuildRustJniTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val rustSources: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val jniLibsDir: DirectoryProperty

    @TaskAction
    fun buildRust() {
        val outJniDir = jniLibsDir.get().asFile
        val rustDir = File(outJniDir.parentFile, "rust")
        val cargoToml = File(rustDir, "Cargo.toml")
        if (!cargoToml.exists()) {
            println("[RUST JNI] Local Rust source hidden/skipped, using existing native libraries.")
            return
        }
        val userHome = System.getProperty("user.home")
        val cargoBin = File(userHome, ".cargo/bin/cargo.exe").let {
            if (it.exists()) it.absolutePath else "cargo"
        }

        val targets = mapOf(
            "aarch64-linux-android" to "arm64-v8a",
            "armv7-linux-androideabi" to "armeabi-v7a"
        )

        for ((rustTarget, androidAbi) in targets) {
            val proc = ProcessBuilder(cargoBin, "build", "--target", rustTarget, "--release")
                .directory(rustDir)
                .redirectErrorStream(true)
                .start()
            val output = proc.inputStream.bufferedReader().readText()
            val exitCode = proc.waitFor()
            if (exitCode != 0) {
                throw GradleException("Rust build failed for $rustTarget:\n$output")
            }

            val builtSo = File(rustDir, "target/$rustTarget/release/librecompress_core.so")
            val abiDir = File(outJniDir, androidAbi).apply { mkdirs() }
            builtSo.copyTo(File(abiDir, "librecompress_core.so"), overwrite = true)
            println("[RUST JNI] Packaged $rustTarget -> jniLibs/$androidAbi/librecompress_core.so (${builtSo.length()} bytes)")
        }
    }
}

tasks.register<BuildRustJniTask>("buildRustJniLibs") {
    rustSources.from(fileTree("src/main/rust") {
        include("Cargo.toml", "Cargo.lock", ".cargo/config.toml", "src/**/*.rs")
    })
    jniLibsDir.set(layout.projectDirectory.dir("src/main/jniLibs"))
}

tasks.configureEach {
    if (name == "preBuild") {
        dependsOn("buildRustJniLibs")
    }
    if (name == "assembleDebug" || name == "assembleRelease") {
        finalizedBy("copyApksToRelease")
    }
}
