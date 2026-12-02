plugins {
    id("com.android.library")
    id("com.google.devtools.ksp")
    id("androidx.room")
}

android {
    namespace = "dev.nativeclients.harbor.core.storage"
    compileSdk = 36

    defaultConfig.minSdk = 26
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

val roomSchemas = layout.projectDirectory.dir("schemas")

room {
    schemaDirectory(roomSchemas.asFile.absolutePath)
}

tasks.withType<Test>().configureEach {
    dependsOn(tasks.named("copyRoomSchemas"))
    inputs.dir(roomSchemas)
    systemProperty("harbor.room.schemas", roomSchemas.asFile.absolutePath)
}

dependencies {
    implementation(project(":core:model"))
    implementation("androidx.room:room-runtime:2.8.0")
    implementation("androidx.room:room-ktx:2.8.0")
    ksp("androidx.room:room-compiler:2.8.0")
    implementation("androidx.datastore:datastore-preferences:1.1.7")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.xerial:sqlite-jdbc:3.41.2.2")
    // Local JVM tests need a working JSONObject in place of the Android stubs.
    testRuntimeOnly("org.json:json:20180813")
}
