plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.google.services)
    alias(libs.plugins.roborazzi)
}

roborazzi {
    outputDir.set(file("src/test/snapshots"))
}

// The contract hash this build is compiled against, baked into BuildConfig from
// the committed one-line artifact (scripts/export_contract.py writes it, CI
// drift-checks it). It exists so a runtime check can compare it to the hub's
// reported contract_version and catch a build that can no longer talk to the
// hub. Read here rather than parsing docs/contracts/CLIENT_CONTRACT.md: this file
// is the hash and nothing else, so there is nothing to misparse.
val contractVersion: String =
    rootProject.projectDir.parentFile.resolve("docs/contracts/client_contract_version.txt").readText().trim()

android {
    namespace = "com.jarvis.app"

    // Android 17. The `37.0` platform is a minor SDK release, so the major and
    // minor levels are set separately — AGP 9's block DSL is the only way to
    // express the minor half.
    compileSdk {
        version = release(37) {
            minorApiLevel = 0
        }
    }

    defaultConfig {
        applicationId = "com.jarvis.app"
        minSdk = 35
        // Minor SDK levels never carry behaviour changes, so targetSdk has no
        // minor component — only the major release is addressable.
        targetSdk {
            version = release(37)
        }
        versionCode = 1
        versionName = "1.0.0"

        buildConfigField("String", "CONTRACT_VERSION", "\"$contractVersion\"")

        resValue("string", "app_name", "Jarvis")
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            // Debug and release have different package ids, so both install side by
            // side — and with the same label they are two identical icons in the
            // launcher, with no way to tell which one you are testing. Name it.
            resValue("string", "app_name", "Jarvis debug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // AGP's defaults only. A project rule file exists when there is a rule
            // to put in it — R8 strips or renames silently, and the failure lands at
            // runtime, so every keep rule should name what it is protecting.
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))

            // Signed with the DEBUG key, deliberately. Without a signingConfig this
            // build emits an unsigned APK that cannot be installed — and a release
            // build you cannot run proves nothing, because R8's failures appear at
            // runtime, not at build time. The signing key has no bearing on R8.
            //
            // Before ANY distribution, generate a real keystore (outside the repo).
            // Android will not update an installed app with a differently-signed
            // APK, so switching keys later means uninstalling first.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        // AGP 9 defaults every build feature to off. resValues carries app_name;
        // buildConfig carries BuildConfig.DEBUG, which is what gates StrictMode.
        resValues = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            // Robolectric runs Room's real SQLite inside a plain JVM unit test. The
            // alternative is an instrumented test, which needs a device CI does not
            // have — and a cache whose queries are only ever compiled and never
            // executed is a cache with untested queries.
            isIncludeAndroidResources = true
        }
    }
}

dependencies {
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.compose.material.icons.core)
    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.core.telecom)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.room.paging)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.paging.runtime)
    implementation(libs.androidx.paging.compose)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.okhttp.eventsource)
    implementation(libs.commonmark)
    implementation(libs.commonmark.ext.gfm.strikethrough)
    implementation(libs.commonmark.ext.gfm.tables)
    implementation(libs.commonmark.ext.autolink)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui.compose)
    implementation(libs.androidx.media3.transformer)
    implementation(libs.filament.android)
    implementation(libs.filament.gltfio)
    implementation(libs.filament.utils)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)

    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)

    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.ui.test.junit4)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit.rule)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.paging.testing)
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.androidx.glance.appwidget.testing)
}
