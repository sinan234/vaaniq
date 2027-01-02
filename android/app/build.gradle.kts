plugins {
    alias(libs.plugins.android.application); alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose); alias(libs.plugins.ksp); alias(libs.plugins.hilt); id("jacoco")
}
android {
    namespace = "io.github.sinan234.vaaniq"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.sinan234.vaaniq"
        minSdk = 29; targetSdk = 36; versionCode = 7; versionName = "0.7.0"
    }
    buildTypes { debug { enableUnitTestCoverage = true }; release { ndk { abiFilters += "arm64-v8a" }; isMinifyEnabled = true; isShrinkResources = true; proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro") } }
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
    implementation(libs.lottie.compose)
    testImplementation(libs.junit)
}

// Coverage gate (Plan V2): the pure-Kotlin core paths — SessionCore and
// IntentRouter, which own every task action — must stay at 100% line and
// class coverage. CI runs jacocoTestCoverageVerification before any APK
// is uploaded; a new core branch without a test fails the build.
// Branch/method counters are reported but not gated: they include
// synthetic data-class/enum methods and defensive null branches that no
// transcript can reach. Measured locally 2027-01-01: SessionCore 461/461
// lines, IntentRouter 244/244 lines (JaCoCo 0.8.12, 40 core tests).
jacoco { toolVersion = "0.8.12" }

val coreCoverageClasses = listOf(
    "**/SessionCore*.class", "**/SessionState*.class", "**/Slot.class",
    "**/ChatMessage.class", "**/DiagEntry.class", "**/ContactOption.class",
    "**/ExecResult*.class", "**/RestartPolicy.class", "**/SessionSettings.class",
    "**/IntentRouter*.class", "**/Intent*.class",
    "**/AppMatcher*.class", "**/AppEntry.class", "**/AppMatch*.class",
    "**/VoiceSelection*.class", "**/VoiceInfo.class", "**/SpeechPhrases*.class",
    "**/AccessibilityPolicy*.class", "**/Verbosity.class",
)

tasks.register<JacocoReport>("jacocoTestReport") {
    dependsOn("testDebugUnitTest")
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
    classDirectories.setFrom(
        fileTree(layout.buildDirectory.dir("tmp/kotlin-classes/debug")) {
            include(coreCoverageClasses)
        },
    )
    sourceDirectories.setFrom(files("src/main/kotlin"))
    executionData.setFrom(
        fileTree(layout.buildDirectory) {
            include("outputs/unit_test_code_coverage/debugUnitTest/testDebugUnitTest.exec")
            include("jacoco/testDebugUnitTest.exec")
        },
    )
}

tasks.register<JacocoCoverageVerification>("jacocoTestCoverageVerification") {
    dependsOn("testDebugUnitTest")
    classDirectories.setFrom(
        fileTree(layout.buildDirectory.dir("tmp/kotlin-classes/debug")) {
            include(coreCoverageClasses)
        },
    )
    sourceDirectories.setFrom(files("src/main/kotlin"))
    executionData.setFrom(
        fileTree(layout.buildDirectory) {
            include("outputs/unit_test_code_coverage/debugUnitTest/testDebugUnitTest.exec")
            include("jacoco/testDebugUnitTest.exec")
        },
    )
    violationRules {
        rule {
            element = "CLASS"
            limit {
                counter = "LINE"
                value = "COVEREDRATIO"
                minimum = "1.00".toBigDecimal()
            }
            limit {
                counter = "CLASS"
                value = "COVEREDRATIO"
                minimum = "1.00".toBigDecimal()
            }
        }
    }
}
