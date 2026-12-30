import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.FileInputStream
import java.util.Properties

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
}

val appVersion: String = providers.gradleProperty("APP_VERSION").orElse("1.0.0").get()
val appVersionCode: Int = providers.gradleProperty("APP_VERSION_CODE").orElse("1").get().toInt()

// Generate single-source-of-truth AppVersion.kt for commonMain
val generatedVersionDir = layout.buildDirectory.dir("generated/source/appVersion/commonMain")
val generateAppVersion by tasks.registering {
    val outDir = generatedVersionDir.get().asFile
    val version = appVersion
    val versionCode = appVersionCode
    outputs.dir(outDir)
    inputs.property("version", version)
    inputs.property("versionCode", versionCode)
    doLast {
        val pkgDir = File(outDir, "com/lixer/dd65trainer")
        pkgDir.mkdirs()
        File(pkgDir, "AppVersion.kt").writeText(
            """
            package com.lixer.dd65trainer

            object AppVersion {
                const val NAME: String = "$version"
                const val CODE: Int = $versionCode
                const val GITHUB_REPO: String = "Lixer666/dd65-trainer"
            }
            """.trimIndent() + "\n"
        )
    }
}

kotlin {
    androidTarget {
        @OptIn(ExperimentalKotlinGradlePluginApi::class)
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    jvm("desktop") {
        @OptIn(ExperimentalKotlinGradlePluginApi::class)
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    sourceSets {
        val desktopMain by getting

        commonMain {
            kotlin.srcDir(generateAppVersion.map { generatedVersionDir.get().asFile })
            dependencies {
                implementation(compose.runtime)
                implementation(compose.foundation)
                implementation(compose.material3)
                implementation(compose.ui)
                implementation(compose.components.resources)
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kotlinx.serialization.json)
            }
        }

        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }

        androidMain.dependencies {
            implementation(libs.androidx.activity.compose)
        }

        desktopMain.dependencies {
            implementation(compose.desktop.currentOs)
            implementation(libs.kotlinx.coroutines.swing)
        }
    }
}

android {
    namespace = "com.lixer.dd65trainer"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.lixer.dd65trainer"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = appVersionCode
        versionName = appVersion
    }

    signingConfigs {
        val ksPath = System.getenv("ANDROID_KEYSTORE_PATH")
        val ksPass = System.getenv("ANDROID_KEYSTORE_PASSWORD")
        val keyAlias = System.getenv("ANDROID_KEY_ALIAS")
        val keyPass = System.getenv("ANDROID_KEY_PASSWORD")
        if (!ksPath.isNullOrBlank() && File(ksPath).exists() && !ksPass.isNullOrBlank() && !keyAlias.isNullOrBlank()) {
            create("release") {
                storeFile = File(ksPath)
                storePassword = ksPass
                this.keyAlias = keyAlias
                this.keyPassword = keyPass ?: ksPass
            }
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

compose.desktop {
    application {
        mainClass = "com.lixer.dd65trainer.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Deb, TargetFormat.AppImage)
            packageName = "dd65-trainer"
            packageVersion = appVersion
            linux {
                iconFile.set(project.file("src/commonMain/composeResources/drawable/dd65_icon.png"))
                menuGroup = "AudioVideo"
            }
        }
    }
}

// Standalone runnable fat/distribution jar task for lightweight Linux auto-update tar.gz
tasks.register<Jar>("desktopUberJar") {
    group = "build"
    description = "Assembles an executable JAR for Linux desktop distribution."
    dependsOn("desktopJar")
    archiveBaseName.set("dd65-trainer")
    archiveVersion.set(appVersion)
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    manifest {
        attributes["Main-Class"] = "com.lixer.dd65trainer.MainKt"
    }
    val desktopJar = tasks.named<Jar>("desktopJar").get().archiveFile
    val runtimeCp = configurations.named("desktopRuntimeClasspath")
    from(desktopJar.map { zipTree(it) })
    from(runtimeCp.map { cp -> cp.files.map { if (it.isDirectory) it else zipTree(it) } })
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
}
