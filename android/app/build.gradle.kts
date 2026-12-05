import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    // AGP 9 compiles Kotlin itself; only the Compose compiler plugin is applied.
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "dev.tempus.app"
    // Current AndroidX needs to compile against 37; target stays 36.
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "io.github.aemiliusxiv.signum"
        minSdk = 26
        targetSdk = 36
        versionCode = 44
        versionName = "1.0.1"

        ndk {
            // The bundled sync engine exists for these two (engine/build.py android).
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    sourceSets {
        // libsyncthing.so per ABI, built and signature-checked by engine/build.py.
        getByName("main").jniLibs.srcDir(rootProject.file("../engine/out/android"))
        // LICENSE, NOTICE and licenses/ from the repository root, for About > Licences.
        getByName("main").assets.srcDir(file("build/generated/licences"))
    }

    packaging {
        // The engine is an executable, not a library: it has to be extracted to disk to run.
        jniLibs.useLegacyPackaging = true
    }

    // Release signing: a keystore.properties outside the repository (path in TEMPUS_SIGNING, or the
    // folder next to it). Without one, release builds come out unsigned; debug builds never need it.
    val signing = (System.getenv("TEMPUS_SIGNING")?.let(::file) ?: rootProject.file("../../ProjectTempus-signing/keystore.properties"))
        .takeIf { it.isFile }
        ?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }
    signingConfigs {
        if (signing != null) create("release") {
            storeFile = file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (signing != null) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    // Screenshot renders of the screens on the JVM (Robolectric), for checking the design without a phone.
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

// One copy of every licence text, at the repository root; the app gets them at build time.
// Sync, not Copy: a text that was removed or renamed must not linger in the app.
val copyLicences by tasks.registering(Sync::class) {
    from(rootProject.file("../LICENSE")) { rename { "00 Signum licence.txt" } }
    from(rootProject.file("../NOTICE")) { rename { "01 Notice.txt" } }
    // The Windows app's own parts aren't in the phone app.
    from(rootProject.file("../licenses")) {
        exclude("QRCoder-MIT.txt", "H.NotifyIcon-MIT.txt", "WindowsCommunityToolkit-MIT.txt", "dotNET-*.txt")
    }
    into(file("build/generated/licences/licences"))
}
tasks.named("preBuild") { dependsOn(copyLicences) }

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.zxing.embedded)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
}
