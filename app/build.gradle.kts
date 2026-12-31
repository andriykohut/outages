import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.metro)
    alias(libs.plugins.androidx.room3)
    alias(libs.plugins.roborazzi)
    alias(libs.plugins.google.services)
    alias(libs.plugins.androidx.baselineprofile)
    alias(libs.plugins.ktlint)
}

kotlin {
    jvmToolchain(25)
}

ktlint {
    version = libs.versions.ktlint.asProvider()
}

roborazzi {
    outputDir.set(file("src/test/screenshots"))
}

// The exported schema JSON is committed: the AutoMigrations of OutagesDatabase are built from it.
room3 {
    schemaDirectory("$projectDir/schemas")
}

// Push is optional: without app/google-services.json the build warns and the app runs without Firebase.
googleServices {
    missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN
}

android {
    namespace = "party.orlyk.outages"
    compileSdk {
        version =
            release(37) {
                minorApiLevel = 2
            }
    }

    defaultConfig {
        applicationId = "io.github.andriykohut.outages"
        minSdk = 26
        targetSdk = 37
        versionCode = 11
        versionName = "0.1.10"

        buildConfigField("String", "SERVER_URL", "\"https://outages.orlyk.party\"")
        buildConfigField("String", "REPOSITORY_URL", "\"https://github.com/andriykohut/outages\"")
    }

    // The key that Google Play knows the uploads by. Its path and password are in ~/.gradle/gradle.properties.
    val uploadStoreFile = providers.gradleProperty("outages.upload.storeFile")
    if (uploadStoreFile.isPresent) {
        signingConfigs.create("upload") {
            storeFile = file(uploadStoreFile.get())
            storePassword = providers.gradleProperty("outages.upload.password").get()
            keyAlias = "upload"
            keyPassword = storePassword
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // The debug key lets anyone build a release; Google Play refuses a bundle signed with it.
            signingConfig = signingConfigs.findByName("upload") ?: signingConfigs.getByName("debug")
        }
    }

    // Android's settings offer the languages that the app has texts in.
    androidResources {
        generateLocaleConfig = true
    }

    // Google Play would install only the phone's languages, and the user can choose another one for the app.
    bundle {
        language {
            enableSplit = false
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

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            // Robolectric's native graphics write HWUI frame logs straight to stderr; this filter silences the native log.
            all { it.environment("ANDROID_LOG_TAGS", "*:s") }
        }
    }
}

dependencies {
    implementation(project(":core"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.metrox.viewmodel)
    implementation(libs.metrox.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.androidx.work.runtime)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
    implementation(libs.play.services.base)
    implementation(libs.androidx.room3.runtime)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.androidx.profileinstaller)
    ksp(libs.androidx.room3.compiler)
    baselineProfile(project(":baselineprofile"))

    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.androidx.glance.appwidget.testing)
    testImplementation(libs.androidx.test.core.ktx)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit.rule)
    // Ktor logs through SLF4J, which prints a warning to stderr when no provider is on the classpath.
    testRuntimeOnly(libs.slf4j.simple)
}
