import java.util.Properties
import java.io.FileInputStream
import java.net.URI
import java.util.Base64
import groovy.json.JsonSlurper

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

val standaloneV1SigningPropertiesFile = System.getenv("INKLOOM_STANDALONE_V1_SIGNING_PROPERTIES")
    ?.takeIf { it.isNotBlank() }
    ?.let(::file)
    ?: rootProject.file("standalone-v1-keystore.properties")
val standaloneV1SigningProperties = Properties().apply {
    if (standaloneV1SigningPropertiesFile.isFile) {
        FileInputStream(standaloneV1SigningPropertiesFile).use(::load)
    }
}
fun standaloneV1SigningValue(property: String, environment: String): String? =
    System.getenv(environment)?.takeIf { it.isNotBlank() }
        ?: standaloneV1SigningProperties.getProperty(property)?.takeIf { it.isNotBlank() }

val standaloneV1StoreFilePath = standaloneV1SigningValue("storeFile", "INKLOOM_STANDALONE_V1_STORE_FILE")
val standaloneV1StorePassword = standaloneV1SigningValue("storePassword", "INKLOOM_STANDALONE_V1_STORE_PASSWORD")
val standaloneV1KeyAlias = standaloneV1SigningValue("keyAlias", "INKLOOM_STANDALONE_V1_KEY_ALIAS")
val standaloneV1KeyPassword = standaloneV1SigningValue("keyPassword", "INKLOOM_STANDALONE_V1_KEY_PASSWORD")
val standaloneV1StoreFile = standaloneV1StoreFilePath?.let { rootProject.file(it) }
val standaloneV1SigningAvailable = standaloneV1StoreFile?.isFile == true &&
    !standaloneV1StorePassword.isNullOrBlank() && !standaloneV1KeyAlias.isNullOrBlank() &&
    !standaloneV1KeyPassword.isNullOrBlank()

val appConfigProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}
fun configuredValue(property: String, environment: String): String? =
    System.getenv(environment)?.trim()?.takeIf { it.isNotEmpty() }
        ?: appConfigProperties.getProperty(property)?.trim()?.takeIf { it.isNotEmpty() }

fun gradleStringLiteral(value: String): String =
    "\"${value.replace("\\", "\\\\").replace("\"", "\\\"")}\""

fun decodeJwtPayload(key: String): Map<*, *>? {
    val segments = key.split('.')
    if (segments.size != 3 || segments.any { it.isEmpty() }) return null
    val payloadSegment = segments[1]
    if (!payloadSegment.matches(Regex("[A-Za-z0-9_-]+")) || payloadSegment.length % 4 == 1) return null
    return runCatching {
        val padding = "=".repeat((4 - payloadSegment.length % 4) % 4)
        val decoded = Base64.getUrlDecoder().decode(payloadSegment + padding)
        (JsonSlurper().parseText(decoded.toString(Charsets.UTF_8)) as? Map<*, *>)
            ?: error("JWT payload is not a JSON object")
    }.getOrNull()
}

fun projectRef(host: String?): String? {
    val normalized = host?.lowercase() ?: return null
    val suffix = ".supabase.co"
    if (!normalized.endsWith(suffix)) return null
    val ref = normalized.removeSuffix(suffix)
    return ref.takeIf { it.isNotBlank() && !it.contains('.') }
}

fun validateCloudConfig(url: String?, key: String?): Pair<String, String> {
    require(!url.isNullOrBlank()) { "SUPABASE_URL is missing" }
    val parsed = requireNotNull(runCatching { URI(url) }.getOrNull()) {
        "SUPABASE_URL must be a valid URI"
    }
    require(parsed.scheme.equals("https", ignoreCase = true) && !parsed.host.isNullOrBlank()) {
        "SUPABASE_URL must be an HTTPS URL with a host"
    }
    require(parsed.userInfo == null && parsed.query == null && parsed.fragment == null) {
        "SUPABASE_URL must not contain credentials, query parameters, or fragments"
    }
    require(parsed.host !in setOf("localhost", "127.0.0.1", "::1")) {
        "SUPABASE_URL must not target a local host"
    }
    require(!key.isNullOrBlank()) { "SUPABASE_ANON_KEY is missing" }
    require(key != "anonPublic") { "placeholder anonPublic is not a public client key" }
    require(!key.contains("service_role", ignoreCase = true) && !key.startsWith("sb_secret_")) {
        "admin or secret Supabase credentials are forbidden in the Android client"
    }
    if (key.startsWith("sb_publishable_")) {
        require(key.matches(Regex("sb_publishable_[A-Za-z0-9_-]+"))) {
            "SUPABASE_ANON_KEY has an invalid sb_publishable_ format"
        }
        return url to key
    }
    require(key.startsWith("eyJ")) {
        "SUPABASE_ANON_KEY must be a legacy anon JWT or sb_publishable_ key"
    }
    val payload = requireNotNull(decodeJwtPayload(key)) {
        "SUPABASE_ANON_KEY must contain a valid base64url JSON JWT payload"
    }
    require(payload["role"] == "anon") {
        "legacy public JWT role must be exactly anon"
    }
    val ref = payload["ref"]
    require(ref == null || (ref is String && ref == projectRef(parsed.host))) {
        "legacy public JWT ref does not match the Supabase project URL"
    }
    val issuer = payload["iss"]
    val acceptedIssuers = setOf("supabase", "${url.trimEnd('/')}/auth/v1")
    require(issuer == null || (issuer is String && issuer in acceptedIssuers)) {
        "legacy public JWT issuer is not an accepted Supabase issuer"
    }
    val expiry = payload["exp"]
    if (expiry != null) {
        require(expiry is Number && expiry.toDouble().isFinite() &&
            expiry.toDouble() > System.currentTimeMillis() / 1000.0) {
            "legacy public JWT expiry is malformed or expired"
        }
    }
    return url to key
}

val cloudConfig = runCatching {
    validateCloudConfig(
        configuredValue("supabase.url", "SUPABASE_URL"),
        configuredValue("supabase.anonKey", "SUPABASE_ANON_KEY"),
    )
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.hashim.notepad"
    compileSdk = 37
    testBuildType = "nativeQa"

    defaultConfig {
        buildConfigField("String", "SUPABASE_URL", gradleStringLiteral(configuredValue("supabase.url", "SUPABASE_URL").orEmpty()))
        buildConfigField("String", "SUPABASE_ANON_KEY", gradleStringLiteral(configuredValue("supabase.anonKey", "SUPABASE_ANON_KEY").orEmpty()))
        applicationId = "com.hashim.notepad"
        minSdk = 29
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 52
        versionName = "0.20.0"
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
    if (standaloneV1SigningAvailable) {
        create("standaloneV1Release") {
            storeFile = standaloneV1StoreFile
            storePassword = standaloneV1StorePassword
            keyAlias = standaloneV1KeyAlias // gitleaks:allow -- variable reference, not a credential value
            keyPassword = standaloneV1KeyPassword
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
            versionNameSuffix = "-syncsafe"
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
        create("cloudRelease") {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            applicationIdSuffix = ".standalone"
            resValue("string", "app_name", "Inkloom")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            matchingFallbacks += listOf("release")
            ndk { abiFilters += listOf("arm64-v8a") }
            val (cloudUrl, cloudKey) = cloudConfig.getOrElse { "" to "" }
            buildConfigField("String", "SUPABASE_URL", gradleStringLiteral(cloudUrl))
            buildConfigField("String", "SUPABASE_ANON_KEY", gradleStringLiteral(cloudKey))
            if (standaloneV1SigningAvailable) {
                signingConfig = signingConfigs.getByName("standaloneV1Release")
            }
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

// Do not let a direct cloudRelease invocation silently create an unsigned or misconfigured APK.
tasks.configureEach {
    if (name in setOf("assembleCloudRelease", "bundleCloudRelease", "packageCloudRelease", "signCloudRelease")) {
        doFirst {
            check(cloudConfig.isSuccess) {
                "cloudRelease requires a valid SUPABASE_URL and public SUPABASE_ANON_KEY; no fallback is permitted"
            }
            check(standaloneV1SigningAvailable) {
                "cloudRelease requires the existing standalone-v1 keystore via INKLOOM_STANDALONE_V1_*; no replacement key is created"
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
