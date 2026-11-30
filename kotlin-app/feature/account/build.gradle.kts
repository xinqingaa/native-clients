plugins {
    id("com.android.library")
}

android {
    namespace = "dev.nativeclients.harbor.feature.account"
    compileSdk = 36

    defaultConfig.minSdk = 26
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures.viewBinding = true
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:design"))
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.fragment:fragment-ktx:1.8.9")
    implementation("androidx.appcompat:appcompat:1.7.1")
}
