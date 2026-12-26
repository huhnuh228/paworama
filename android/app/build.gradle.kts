plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val updateRepository = providers.gradleProperty("paworamaUpdateRepository").orElse("huhnuh228/paworama").get()
require(updateRepository.isEmpty() || updateRepository.matches(Regex("[A-Za-z0-9-]+/[A-Za-z0-9_.-]+")))
val releaseVersion = providers.gradleProperty("paworamaVersionName").orElse("1.0.0").get()
require(releaseVersion.matches(Regex("[0-9]+[.][0-9]+[.][0-9]+")))
val releaseCode = providers.gradleProperty("paworamaVersionCode").orElse("53").get().toInt()
require(releaseCode in 1..2_100_000_000)

android {
    androidResources { noCompress += "tflite" }
    namespace = "dev.pawllpaper.app"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        applicationId = "dev.pawllpaper.app"
        targetSdk = 37
        versionCode = releaseCode
        versionName = releaseVersion
        buildConfigField("String", "UPDATE_REPOSITORY", "\"$updateRepository\"")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
}

dependencies {
    androidTestImplementation("androidx.room:room-runtime:2.8.5")
    implementation(project(":feature:live-wallpaper"))
    androidTestImplementation(project(":feature:preview"))
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation(platform("androidx.compose:compose-bom:2026.12.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation(project(":ui:design-system"))
    implementation(project(":core:engine"))
    implementation(project(":core:model"))
    implementation(project(":core:storage"))
    implementation(project(":core:network"))
    implementation(project(":feature:library"))
    implementation("io.coil-kt:coil:2.7.0")
    implementation(project(":feature:devices"))
    implementation(project(":feature:playlists"))
    implementation(project(":feature:settings"))
}

