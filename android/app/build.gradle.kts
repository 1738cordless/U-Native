import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "org.unative.app"
    compileSdk = 35
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "org.unative.app"
        minSdk = 29 // Android 10+ (ARM64 + Vulkan 1.1/1.3)
        targetSdk = 35
        versionCode = 23
        versionName = "0.23"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++20", "-O3", "-fPIC")
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-DUNATIVE_ENABLE_VULKAN=ON",
                    "-DUNATIVE_BUILD_CLI=OFF",
                    "-DUNATIVE_BUILD_TESTS=OFF"
                )
            }
        }
    }

    signingConfigs {
        getByName("debug") {
            // Shared open-source alpha signing keystore so local builds and GitHub Actions
            // release APKs always share the exact same certificate (seamless in-place updates!).
            storeFile = file("unative-alpha.keystore")
            storePassword = "android"
            keyAlias = "unative_alpha"
            keyPassword = "android"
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
        }
        debug {
            isDebuggable = true
            applicationIdSuffix = ".debug"
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    applicationVariants.all {
        val ver = versionName
        outputs.all {
            val out = this as? com.android.build.gradle.internal.api.BaseVariantOutputImpl
            out?.outputFileName = "U Native $ver.apk"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}

// Re-sign debug APKs with APK Signature Scheme v3 + unative-rotation.lineage so devices
// running BOTH pre-v0.19 builds (86:B8:E5:57...) AND v0.19+ builds (b6:0e:7f:7a...)
// update cleanly in-place with zero "package conflicts with existing package" errors.
tasks.matching { it.name == "packageDebug" }.configureEach {
    doLast {
        val lineageFile = file("unative-rotation.lineage")
        val keystoreFile = file("unative-alpha.keystore")
        if (!lineageFile.exists() || !keystoreFile.exists()) return@doLast

        val isWindows = System.getProperty("os.name").lowercase().contains("win")
        val apksignerName = if (isWindows) "apksigner.bat" else "apksigner"
        val buildToolsDir = File(android.sdkDirectory, "build-tools")
        val apksigner = buildToolsDir.listFiles()
            ?.filter { it.isDirectory }
            ?.sortedByDescending { it.name }
            ?.map { File(it, apksignerName) }
            ?.firstOrNull { it.exists() }
            ?: error("apksigner not found under ${buildToolsDir.absolutePath}")

        val apkDir = layout.buildDirectory.dir("outputs/apk/debug").get().asFile
        val apkFiles = apkDir.listFiles { f -> f.isFile && f.name.endsWith(".apk") } ?: emptyArray()
        apkFiles.forEach { apk ->
            val tmpSigned = File(apk.parentFile, "${apk.name}.v3tmp")
            val cmd = listOf(
                apksigner.absolutePath, "sign",
                "--ks", keystoreFile.absolutePath,
                "--ks-key-alias", "unative_alpha",
                "--ks-pass", "pass:android",
                "--key-pass", "pass:android",
                "--lineage", lineageFile.absolutePath,
                "--v1-signing-enabled", "false",
                "--v2-signing-enabled", "false",
                "--v3-signing-enabled", "true",
                "--rotation-min-sdk-version", "28",
                "--min-sdk-version", "29",
                "--out", tmpSigned.absolutePath,
                apk.absolutePath
            )
            val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
            val out = proc.inputStream.bufferedReader().readText()
            val rc = proc.waitFor()
            if (rc != 0) {
                tmpSigned.delete()
                error("apksigner v3 lineage signing failed (exit $rc):\n$out")
            }
            if (!tmpSigned.renameTo(apk)) {
                tmpSigned.copyTo(apk, overwrite = true)
                tmpSigned.delete()
            }
            logger.lifecycle("Signed ${apk.name} with APK Signature Scheme v3 lineage (minSdk=29)")
        }
    }
}
