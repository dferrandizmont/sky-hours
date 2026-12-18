import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "es.skyhours.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "es.skyhours.app"
        minSdk = 34
        targetSdk = 37
        versionCode = 10
        versionName = "1.4.0"
    }

    // The upload key stays outside the repository: `key.properties` in the repo root (ignored by git)
    // holds storeFile, storePassword, keyAlias and keyPassword; see key.properties.example.
    val keyProperties = Properties()
    val keyPropertiesFile = rootProject.file("key.properties")
    if (keyPropertiesFile.exists()) {
        keyPropertiesFile.inputStream().use { keyProperties.load(it) }
    }

    signingConfigs {
        if (keyPropertiesFile.exists()) {
            create("release") {
                storeFile = file(keyProperties.getProperty("storeFile"))
                storePassword = keyProperties.getProperty("storePassword")
                keyAlias = keyProperties.getProperty("keyAlias")
                keyPassword = keyProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // Without key.properties the release build falls back to the debug key (it installs, but it
            // is NOT the upload key and Play will not take it).
            signingConfig = if (keyPropertiesFile.exists()) {
                signingConfigs.getByName("release")
            } else {
                logger.warn("key.properties not found: the release build is signed with the DEBUG key.")
                signingConfigs.getByName("debug")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.testLogging.events("skipped")
            // Reference PNGs are generated outside the app; their presence must invalidate a skipped test.
            it.inputs.files(fileTree("../tools/wallpapers/output") { include("*.png") })
            // CI splits the unit tests across machines with -PtestShard. The five shards cover every
            // test class exactly once; without the property every test runs.
            val pkg = "es/skyhours/app"
            val live = "$pkg/sky/LiveSkyRenderTest*"
            val shots = listOf("$pkg/ui/*ShotsTest*", "$pkg/ui/ScreenshotsTest*")
            when (val shard = providers.gradleProperty("testShard").orNull) {
                null -> Unit
                "live" -> it.include(live)
                "sky" -> { it.include("$pkg/sky/**"); it.exclude(live) }
                "shots" -> it.include(shots)
                "ui" -> { it.include("$pkg/ui/**"); it.exclude(shots) }
                "rest" -> it.exclude("$pkg/sky/**", "$pkg/ui/**")
                else -> throw GradleException("Unknown testShard '$shard': use live, sky, shots, ui or rest.")
            }
        }
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.navigation:navigation-compose:2.10.2")
    implementation("androidx.datastore:datastore-preferences:1.3.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
