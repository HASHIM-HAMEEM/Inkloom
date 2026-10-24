import java.util.Properties
import java.io.FileInputStream

val releaseSigningPropertiesFile = System.getenv("NOTEPAD_RELEASE_SIGNING_PROPERTIES")
    ?.takeIf { it.isNotBlank() }
    ?.let(::file)
    ?: rootProject.file("keystore.properties")
val releaseSigningProperties = Properties().apply {
    if (releaseSigningPropertiesFile.isFile) {
        FileInputStream(releaseSigningPropertiesFile).use(::load)
    }
}
fun releaseSigningValue(property: String, environment: String): String? =
    System.getenv(environment)?.takeIf { it.isNotBlank() }
        ?: releaseSigningProperties.getProperty(property)?.takeIf { it.isNotBlank() }

val releaseStoreFilePath = releaseSigningValue("storeFile", "NOTEPAD_RELEASE_STORE_FILE")
val releaseStorePassword = releaseSigningValue("storePassword", "NOTEPAD_RELEASE_STORE_PASSWORD")
val releaseKeyAlias = releaseSigningValue("keyAlias", "NOTEPAD_RELEASE_KEY_ALIAS")
val releaseKeyPassword = releaseSigningValue("keyPassword", "NOTEPAD_RELEASE_KEY_PASSWORD")
val releaseStoreFile = releaseStoreFilePath?.let { rootProject.file(it) }
val ownerReleaseSigningAvailable = releaseStoreFile?.isFile == true &&
    !releaseStorePassword.isNullOrBlank() && !releaseKeyAlias.isNullOrBlank() && !releaseKeyPassword.isNullOrBlank()

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.hashim.notepad"
    compileSdk = 37
    testBuildType = "nativeQa"

    defaultConfig {
        val props = Properties().apply { rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }
        fun cfg(key: String, env: String) = (props.getProperty(key) ?: System.getenv(env) ?: "").replace("\"", "")
        buildConfigField("String", "SUPABASE_URL", "\"${cfg("supabase.url", "SUPABASE_URL")}\"")
        val anonKey = cfg("supabase.anonKey", "SUPABASE_ANON_KEY").ifEmpty { cfg("supabase.anonKey", "anonPublic") }
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"$anonKey\"")
        applicationId = "com.hashim.notepad"
        minSdk = 29
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 42
        versionName = "0.19.0"
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    signingConfigs {
        if (ownerReleaseSigningAvailable) {
            create("ownerRelease") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".fullpreview"
            versionNameSuffix = "-ui1"
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (ownerReleaseSigningAvailable) {
                signingConfig = signingConfigs.getByName("ownerRelease")
            } else {
                logger.lifecycle("Release signing is not configured; release artifacts will be UNSIGNED. Provide an owner keystore via keystore.properties or NOTEPAD_RELEASE_* environment variables.")
            }
        }
        create("releaseTest") {
            initWith(getByName("release"))
            isMinifyEnabled = false
            isShrinkResources = false
            matchingFallbacks += listOf("release")
            applicationIdSuffix = ".fullpreview"
            signingConfig = signingConfigs.getByName("debug")
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        }
        create("preview") {
            initWith(getByName("release"))
            applicationIdSuffix = ".fullpreview"
            versionNameSuffix = "-readingux1"
            matchingFallbacks += listOf("release")
            signingConfig = signingConfigs.getByName("debug")
        }
        create("nativeQa") {
            initWith(getByName("releaseTest"))
            applicationIdSuffix = ".nativeqa"
            versionNameSuffix = "-nativeqa"
            resValue("string", "app_name", "NotePad QA")
            signingConfig = signingConfigs.getByName("debug")
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true; resValues = true }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        resources.excludes += "org/bouncycastle/pqc/**"
    }
    testOptions {
        unitTests {
            // Screenshot tests (Robolectric native graphics + Roborazzi) need merged resources/fonts.
            isIncludeAndroidResources = true
            all {
                it.systemProperty("roborazzi.test.record", "true")
                it.systemProperty("robolectric.graphicsMode", "NATIVE")
                it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
                it.maxHeapSize = "3g"
            }
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.text.google.fonts)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.ink.authoring)
    implementation(libs.ink.brush)
    implementation(libs.ink.geometry)
    implementation(libs.ink.rendering)
    implementation(libs.ink.strokes)
    implementation(libs.ink.storage)
    implementation(libs.ink.nativeloader)
    implementation(libs.input.motionprediction)
    implementation(libs.pdfium.android)
    implementation(libs.play.services.mlkit.document.scanner)
    implementation(libs.mlkit.digital.ink)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.work.runtime)
    implementation(libs.reorderable)
    implementation(libs.pdfbox.android)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.tesseract4android)

    testImplementation(libs.junit)
    testImplementation("org.json:json:20240303")
    // Host-side UI rendering for design review (writes PNGs under app/build/shots).
    testImplementation(platform(libs.compose.bom))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("org.robolectric:robolectric:4.17")
    testImplementation("androidx.work:work-testing:2.12.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.77.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.77.0")
    add("releaseTestImplementation", platform(libs.compose.bom))
    add("releaseTestImplementation", "androidx.compose.ui:ui-test-manifest")
    add("nativeQaImplementation", platform(libs.compose.bom))
    add("nativeQaImplementation", "androidx.compose.ui:ui-test-manifest")
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}

// Folio wraps a few Material 3 primitives (bottom sheets) whose types are still marked experimental.
kotlin {
    compilerOptions {
        optIn.add("androidx.compose.material3.ExperimentalMaterial3Api")
    }
}
