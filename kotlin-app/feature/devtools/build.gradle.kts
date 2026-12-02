plugins {
    id("com.android.library")
}

android {
    namespace = "dev.nativeclients.harbor.feature.devtools"
    compileSdk = 36

    defaultConfig.minSdk = 26
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures.viewBinding = true
}

androidComponents.beforeVariants(androidComponents.selector().withBuildType("release")) {
    it.enable = false
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:chart-native"))
    implementation(project(":core:design"))
    implementation(project(":core:network"))
    implementation(project(":core:storage"))
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.fragment:fragment-ktx:1.8.9")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("androidx.appcompat:appcompat:1.7.1")
}
