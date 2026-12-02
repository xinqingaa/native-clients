import java.net.URI

plugins {
    id("com.android.application")
}

val mockUrl = providers.gradleProperty("harborMockUrl").orElse("http://127.0.0.1:4317").get()
val mockOrigin = URI(mockUrl)
require(
    mockOrigin.host != null && mockOrigin.rawUserInfo == null && mockOrigin.rawQuery == null &&
        mockOrigin.rawFragment == null && mockOrigin.rawPath in setOf("", "/") &&
        mockOrigin.port <= 65535 &&
        (mockOrigin.scheme == "https" ||
            mockOrigin.scheme == "http" && mockOrigin.host == "127.0.0.1" && mockOrigin.port > 0)
) { "harborMockUrl must be an HTTPS origin or an HTTP origin on 127.0.0.1 with a port." }

android {
    namespace = "dev.nativeclients.harbor"
    compileSdk = 36
    buildToolsVersion = "36.1.0"

    defaultConfig {
        applicationId = "dev.nativeclients.harbor"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        resourceConfigurations += listOf("zh", "en")
        // AAPT2 的语言筛选需显式列出现有依赖提供的中英文地区变体。
        resourceConfigurations += listOf(
            "zh-rCN", "zh-rHK", "zh-rTW",
            "en-rAU", "en-rCA", "en-rGB", "en-rIN", "en-rXC",
        )
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
        viewBinding = true
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            buildConfigField("String", "MARKET_BASE_URL", "\"$mockUrl\"")
        }
        release {
            buildConfigField("String", "MARKET_BASE_URL", "\"\"")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    packaging {
        resources.excludes += setOf(
            "META-INF/AL2.0",
            "META-INF/LGPL2.1",
            "META-INF/LICENSE*",
            "META-INF/NOTICE*",
        )
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:chart-native"))
    implementation(project(":core:design"))
    implementation(project(":core:network"))
    implementation(project(":core:storage"))
    implementation(project(":feature:market"))
    implementation(project(":feature:community"))
    implementation(project(":feature:trade"))
    implementation(project(":feature:account"))
    debugImplementation(project(":feature:devtools"))
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.fragment:fragment-ktx:1.8.9")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
}
