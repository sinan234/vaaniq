plugins {
    alias(libs.plugins.android.application); alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose); alias(libs.plugins.ksp); alias(libs.plugins.hilt)
}
android {
    namespace = "io.github.sinan234.vaaniq"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.sinan234.vaaniq"
        minSdk = 29; targetSdk = 36; versionCode = 2; versionName = "0.2.0-alpha"
    }
    buildTypes { release { ndk { abiFilters += "arm64-v8a" }; isMinifyEnabled = true; isShrinkResources = true; proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17); allWarningsAsErrors.set(true) } }
    buildFeatures { compose = true }
    lint { warningsAsErrors = true; abortOnError = true; disable += setOf("GradleDependency", "AndroidGradlePluginVersion", "NewerVersionAvailable", "ChromeOsAbiSupport") }
    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
}
dependencies {
    implementation(project(":feature-ui")); implementation(project(":core-domain")); implementation(project(":core-android"))
    implementation(project(":security-storage")); implementation(project(":engine-api")); implementation(project(":engine-llama"))
    implementation(platform(libs.compose.bom)); implementation(libs.compose.ui); implementation(libs.compose.material3)
    implementation(libs.activity.compose); implementation(libs.coroutines.android); implementation(libs.hilt.android); ksp(libs.hilt.compiler)
    testImplementation(libs.junit)
}
