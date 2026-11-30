plugins {
    id("com.android.library")
}

android {
    namespace = "dev.nativeclients.harbor.feature.trade"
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
    implementation("androidx.fragment:fragment-ktx:1.8.9")
}
