import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.hilt)
    alias(libs.plugins.kotlin.json)
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

val parallelPackage = providers.gradleProperty("parallelPackage").map(String::toBoolean).orElse(false)
val cleanInstallPackage = providers.gradleProperty("cleanInstallPackage").map(String::toBoolean).orElse(false)

val localConfig = Properties().apply {
    rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use(::load)
}
val anthropicModel = localConfig.getProperty("anthropic.model", "claude-haiku-5-5")
require(anthropicModel.matches(Regex("[a-zA-Z0-9.-]+")))

android {
    namespace = "br.com.paliodash.pro"
    compileSdk = 36

    defaultConfig {
        applicationId = "br.com.paliodash.pro"
        minSdk = 23
        targetSdk = 35
        versionCode = 25
        versionName = "0.9.2"
        buildConfigField("String", "ANTHROPIC_MODEL", 34.toChar() + anthropicModel + 34.toChar())
        manifestPlaceholders["launcherLabel"] = "@string/app_name"
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    signingConfigs {
        named("debug") {
            val ciKeystore = System.getenv("DEBUG_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }?.let(::file)?.takeIf { it.isFile }
            if (ciKeystore != null) {
                storeFile = ciKeystore
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        debug {
            when {
                cleanInstallPackage.get() -> {
                    applicationIdSuffix = ".car"
                    manifestPlaceholders["launcherLabel"] = "@string/app_name"
                }
                parallelPackage.get() -> {
                    applicationIdSuffix = ".preview"
                    manifestPlaceholders["launcherLabel"] = "Dado Dash Preview"
                }
            }
        }
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            isDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
            when {
                cleanInstallPackage.get() -> {
                    applicationIdSuffix = ".car"
                    manifestPlaceholders["launcherLabel"] = "@string/app_name"
                }
                parallelPackage.get() -> {
                    applicationIdSuffix = ".preview"
                    manifestPlaceholders["launcherLabel"] = "Dado Dash Preview"
                }
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.adaptive)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.work)
    implementation(libs.retrofit)
    implementation(libs.retrofit.json)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.json)
    implementation(libs.androidx.room.runtime)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.car.app)
    implementation(libs.androidx.car.app.projected)

    testImplementation(libs.junit)
}
