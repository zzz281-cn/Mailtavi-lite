import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// External-only release signing. Never commit keystore files or credentials.
// If no signing fields are set, Release builds remain unsigned for local R8 checks.
// If partial or invalid signing fields are set, fail fast rather than silently producing an unsigned APK.
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.isFile) {
        keystorePropsFile.inputStream().use { load(it) }
    }
}
fun signingValue(propKey: String, envKey: String): String? =
    (keystoreProps.getProperty(propKey) ?: System.getenv(envKey))?.trim()?.takeIf { it.isNotEmpty() }

val releaseStorePath = signingValue("storeFile", "ZMAIL_KEYSTORE_FILE")
val releaseStorePassword = signingValue("storePassword", "ZMAIL_KEYSTORE_PASSWORD")
val releaseKeyAlias = signingValue("keyAlias", "ZMAIL_KEY_ALIAS")
val releaseKeyPassword = signingValue("keyPassword", "ZMAIL_KEY_PASSWORD")
val isTempTestSigning = System.getenv("ZMAIL_TEMP_TEST_SIGNING")?.equals("true", ignoreCase = true) == true

val signingFields = mapOf(
    "storeFile / ZMAIL_KEYSTORE_FILE" to releaseStorePath,
    "storePassword / ZMAIL_KEYSTORE_PASSWORD" to releaseStorePassword,
    "keyAlias / ZMAIL_KEY_ALIAS" to releaseKeyAlias,
    "keyPassword / ZMAIL_KEY_PASSWORD" to releaseKeyPassword
)
val anySigningFieldSet = signingFields.values.any { it != null }
val hasReleaseSigning = if (anySigningFieldSet) {
    val missing = signingFields.filterValues { it == null }.keys
    if (missing.isNotEmpty()) {
        throw GradleException(
            "Incomplete release signing config. Missing: ${missing.joinToString(", ")}. " +
                "Provide all four values externally (keystore.properties or ZMAIL_KEYSTORE_* env vars) or unset all to build unsigned."
        )
    }
    val storeFileObj = file(releaseStorePath!!)
    if (!storeFileObj.isFile) {
        throw GradleException("Release keystore file not found: ${storeFileObj.absolutePath}")
    }
    if (isTempTestSigning) {
        logger.warn("WARNING: Building Release APK with TEMPORARY TEST SIGNING KEY (not for production distribution).")
    }
    true
} else {
    if (isTempTestSigning) {
        throw GradleException("ZMAIL_TEMP_TEST_SIGNING=true was set without signing credentials.")
    }
    false
}

android {
    namespace = "com.zmail"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.zmail.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 11
        versionName = "0.5.6"
    }

    if (hasReleaseSigning) {
        signingConfigs {
            create("release") {
                storeFile = file(releaseStorePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (hasReleaseSigning) {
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
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/license.txt",
                "META-INF/LICENSE.md",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
                "META-INF/notice.txt",
                "META-INF/NOTICE.md",
                "META-INF/INDEX.LIST",
                "META-INF/*.kotlin_module"
            )
        }
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:otp"))
    implementation(project(":core:network"))
    implementation(project(":core:security"))
    implementation(project(":core:protocol-imap"))
    implementation(project(":core:protocol-smtp"))
    implementation(project(":core:protocol-graph"))
    implementation(project(":core:backup"))
    implementation(project(":core:storage"))
    implementation(project(":core:sync"))
    implementation(project(":feature:inbox"))
    implementation(project(":feature:reader"))
    implementation(project(":feature:composer"))
    implementation(project(":feature:accounts"))
    implementation(project(":feature:maintenance"))
    implementation(project(":feature:settings"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.browser)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
}
