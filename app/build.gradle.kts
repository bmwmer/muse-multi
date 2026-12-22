import java.security.MessageDigest
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use(::load)
    }
}

val spacePropertiesFile = rootProject.file("space.properties")
val spaceProperties = Properties().apply {
    if (spacePropertiesFile.exists()) {
        spacePropertiesFile.inputStream().use(::load)
    }
}

// space.properties tidak ikut git (berisi URL + client key). CI bisa memberi
// nilai yang sama lewat environment variable supaya APK hasil CI tidak kena
// 403 dari worker yang memasang secret CLIENT_KEY.
val rawSpaceUrl = spaceProperties.getProperty("space.url", "").trim()
    .ifEmpty { System.getenv("MUSESPACE_URL").orEmpty().trim() }
val rawSpaceClientKey = spaceProperties.getProperty("space.clientKey", "").trim()
    .ifEmpty { System.getenv("MUSESPACE_CLIENT_KEY").orEmpty().trim() }
val spaceMask = MessageDigest.getInstance("SHA-256")
    .digest("$rawSpaceUrl|$rawSpaceClientKey|muse-space-vault-v1".toByteArray(Charsets.UTF_8))
fun encodeSecretHex(plain: String, mask: ByteArray): String {
    if (plain.isEmpty()) return ""
    val bytes = plain.toByteArray(Charsets.UTF_8)
    val sb = StringBuilder(bytes.size * 2)
    for (i in bytes.indices) {
        val salt = ((i * 31 + 17) and 0xFF)
        val enc = ((bytes[i].toInt() and 0xFF) xor (mask[i % mask.size].toInt() and 0xFF) xor salt) and 0xFF
        sb.append(String.format("%02x", enc))
    }
    return sb.toString()
}

val spaceMaskHex = spaceMask.joinToString("") { String.format("%02x", it.toInt() and 0xFF) }
val spaceEndpointHex = encodeSecretHex(rawSpaceUrl, spaceMask)
val spaceClientKeyHex = encodeSecretHex(rawSpaceClientKey, spaceMask)

android {
    namespace = "com.museai.container"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.peraja.musemulti"
        minSdk = 26
        targetSdk = 35
        versionCode = 14
        versionName = "1.4.6"

        buildConfigField("String", "SPACE_MASK_HEX", "\"$spaceMaskHex\"")
        buildConfigField("String", "SPACE_EP_HEX", "\"$spaceEndpointHex\"")
        buildConfigField("String", "SPACE_CK_HEX", "\"$spaceClientKeyHex\"")
    }

    signingConfigs {
        if (keystorePropertiesFile.exists()) {
            create("release") {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
                enableV1Signing = true
                enableV2Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (keystorePropertiesFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
}

dependencies {
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.2")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.webkit:webkit:1.14.0")

    implementation(platform("androidx.compose:compose-bom:2025.06.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    testImplementation("junit:junit:4.13.2")
}
