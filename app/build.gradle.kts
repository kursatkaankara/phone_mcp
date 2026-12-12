import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Release signing. By default the key committed in app/signing/ is used, so every build (local or
// CI) is signed with the same key and new versions install over old ones. A keystore passed through
// the environment (PHONE_MCP_KEYSTORE*, e.g. from GitHub Actions secrets) takes precedence.
data class ReleaseKey(val store: File, val storePassword: String, val alias: String, val keyPassword: String)

val releaseKey: ReleaseKey? = run {
    val envStore = System.getenv("PHONE_MCP_KEYSTORE")?.let { file(it) }?.takeIf { it.isFile }
    if (envStore != null) {
        val storePassword = System.getenv("PHONE_MCP_KEYSTORE_PASSWORD").orEmpty()
        return@run ReleaseKey(
            store = envStore,
            storePassword = storePassword,
            alias = System.getenv("PHONE_MCP_KEY_ALIAS").orEmpty(),
            // PKCS12 keystores (keytool's default) use the store password for the key too.
            keyPassword = System.getenv("PHONE_MCP_KEY_PASSWORD")?.takeIf { it.isNotEmpty() } ?: storePassword,
        )
    }
    val propsFile = file("signing/release.properties").takeIf { it.isFile } ?: return@run null
    val props = Properties().apply { propsFile.inputStream().use { load(it) } }
    ReleaseKey(
        store = file("signing/${props.getProperty("storeFile")}"),
        storePassword = props.getProperty("storePassword"),
        alias = props.getProperty("keyAlias"),
        keyPassword = props.getProperty("keyPassword"),
    )
}

android {
    namespace = "dev.phonemcp.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.phonemcp"
        minSdk = 26
        targetSdk = 35
        versionCode = providers.gradleProperty("appVersionCode").orNull?.toInt() ?: 1
        versionName = providers.gradleProperty("appVersionName").orNull ?: "0.1.0-dev"
    }

    signingConfigs {
        releaseKey?.let { key ->
            create("release") {
                storeFile = key.store
                storePassword = key.storePassword
                keyAlias = key.alias
                keyPassword = key.keyPassword
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            // Ktor and kotlinx.serialization rely on reflection/service loading; keep the code as is.
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/INDEX.LIST",
                "/META-INF/DEPENDENCIES",
                "/META-INF/io.netty.versions.properties",
                "/META-INF/versions/9/previous-compilation-data.bin",
            )
        }
    }

    lint {
        checkReleaseBuilds = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":mcp-core"))
    implementation(project(":connectors:messages"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.core)
    debugImplementation(libs.compose.ui.tooling)
}
