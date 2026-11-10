import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
}

// the one place the version is written: Android, the desktop installers and the About text all read it
// (iOS keeps its own in iosApp/iosApp/Info.plist: CFBundleShortVersionString and CFBundleVersion)
val appVersion = "1.5"
val appVersionCode = 6

// APP_VERSION for the app's About section and status bar, generated so it can't drift from the build
val generateVersion by tasks.registering {
    val out = layout.buildDirectory.dir("generated/version")
    val v = appVersion
    inputs.property("version", v)
    outputs.dir(out)
    doLast {
        val f = out.get().file("dz/kay/sqlab/platform/Version.kt").asFile
        f.parentFile.mkdirs()
        f.writeText("package dz.kay.sqlab.platform\n\n/** Generated from appVersion in composeApp/build.gradle.kts. */\nconst val APP_VERSION = \"$v\"\n")
    }
}

kotlin {
    // expect/actual objects (Fs) are fine for this app; hide the Beta notice
    compilerOptions { freeCompilerArgs.add("-Xexpect-actual-classes") }

    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }

    // Linux, Windows and macOS: one JVM build with Compose for Desktop
    jvm("desktop")

    listOf(
        iosArm64(),
        iosSimulatorArm64(),
    ).forEach { iosTarget ->
        iosTarget.binaries.framework {
            baseName = "ComposeApp"
            isStatic = true
        }
    }

    sourceSets {
        androidMain.dependencies {
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.core)
            implementation(libs.kotlinx.coroutines.android)
        }
        val desktopMain by getting {
            dependencies {
                implementation(compose.desktop.currentOs)
                implementation(libs.kotlinx.coroutines.swing)
            }
        }
        // engine tests run on the JVM target, which has the real bundled SQLite: ./gradlew :composeApp:desktopTest
        val desktopTest by getting {
            dependencies {
                implementation(kotlin("test"))
            }
        }
        commonMain {
            kotlin.srcDir(generateVersion)
        }
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation(libs.material.icons.extended)
            implementation(libs.androidx.sqlite.bundled)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
        }
    }
}

android {
    namespace = "dz.kay.sqlab"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "dz.kay.sqlab"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = appVersionCode
        versionName = appVersion
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            // Signed with the debug key so you can share the APK with classmates right away.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

compose.desktop {
    application {
        mainClass = "dz.kay.sqlab.MainKt"
        nativeDistributions {
            // each installer is built on its own OS (jpackage can't cross-build)
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb, TargetFormat.Rpm)
            packageName = "SQLab"
            packageVersion = "$appVersion.0"
            description = "Offline Oracle SQL and PL/SQL workbench"
            vendor = "Abdelillah"
            macOS { bundleID = "dz.kay.sqlab"; iconFile.set(project.file("icons/SQLab.icns")) }
            windows {
                menuGroup = "SQLab"
                // installs for the current user (no admin); the folder can be changed, e.g. away from a locked D:\
                perUserInstall = true
                dirChooser = true
                shortcut = true
                upgradeUuid = "6f2a8c1e-4b7d-4e2a-9c3f-5a1d8e0b7c24"
                iconFile.set(project.file("icons/SQLab.ico"))
            }
            linux { packageName = "sqlab"; menuGroup = "Development"; iconFile.set(project.file("icons/SQLab.png")) }
        }
    }
}
