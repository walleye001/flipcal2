plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.evdeman.flip2calendar"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.evdeman.flip2calendar"
        minSdk = 29
        targetSdk = 36
        versionCode = 28
        versionName = "2.1.0-beta.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "GOOGLE_CLIENT_ID", "\"\"")
        buildConfigField("String", "GOOGLE_CLIENT_SECRET", "\"\"")
        buildConfigField("String", "FORK_RELEASE_TAG", "\"v2.1.0-beta.1\"")
    }

    buildFeatures {
        buildConfig = true
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.jvmArgs("--add-opens=java.base/java.net=ALL-UNNAMED")
            if (project.hasProperty("renderReleasePreviews")) {
                it.systemProperty("flipcal2.previewDir", rootProject.file("docs/images").absolutePath)
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (project.hasProperty("signBetaWithExistingKey")) {
                signingConfig = signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
        isCoreLibraryDesugaringEnabled = true
    }
    packaging {
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt"
            )
        }
    }
}

abstract class PrepareLicenseAssets : Copy() {
    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty
}

val prepareLicenseAssets by tasks.registering(PrepareLicenseAssets::class) {
    from(rootProject.file("LICENSE"), rootProject.file("NOTICE"))
    outputDirectory.set(layout.buildDirectory.dir("generated/licenseAssets"))
    into(outputDirectory)
}

androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(prepareLicenseAssets) { it.outputDirectory }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.4")
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.constraintlayout)
    implementation("com.google.android.gms:play-services-auth:21.2.0")
    implementation("com.google.apis:google-api-services-calendar:v3-rev20231123-2.0.0")
    implementation("com.google.api-client:google-api-client-android:2.2.0")
    implementation("com.google.oauth-client:google-oauth-client-jetty:1.34.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    implementation("org.mnode.ical4j:ical4j:4.5.0")
    testImplementation(libs.junit)
    testImplementation("org.robolectric:robolectric:4.14.1")
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}