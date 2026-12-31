plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.kotlinCompose)
    alias(libs.plugins.hiltAndroid)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlinSerialization)
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

android {
    namespace = "com.anthonyla.paperize"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    signingConfigs {
        create("release") {
            val storeFilePath = System.getenv("SIGNING_KEYSTORE_PATH")
            if (storeFilePath != null) {
                storeFile = file(storeFilePath)
                storePassword = System.getenv("SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            }
        }
    }

    listOf("test", "androidTest").forEach {
        sourceSets.getByName(it).kotlin.directories.add("$projectDir/src/sharedTest/java")
    }

    sourceSets.getByName("androidTest").assets.directories.add("$projectDir/schemas")

    defaultConfig {
        applicationId = "com.anthonyla.paperize"
        minSdk = 31
        targetSdk = 37
        versionCode = 62
        versionName = "5.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        @Suppress("UnstableApiUsage")
        generateLocaleConfig = true
    }

    testOptions {
        // Log has no JVM implementation.
        unitTests.isReturnDefaultValues = true
    }

    lint {
        // Crowdin exports no "many" form for Romance languages; Android falls back to "other".
        disable += "MissingQuantity"
        disable += "ComposeModifierMissing"
        disable += listOf("AndroidGradlePluginVersion", "GradleDependency", "NewerVersionAvailable")
        warningsAsErrors = true
    }

    // F-Droid cannot reproduce or read the encrypted dependency block.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

val checkCommits =
    tasks.register<Exec>("checkCommits") {
        workingDir = rootDir
        commandLine("git", "-c", "alias.x=!sh .githooks/check-commits", "x")
    }

tasks.withType<Test>().configureEach {
    dependsOn(checkCommits)
    inputs.files(
        rootProject.files(
            "settings.gradle.kts",
            "site/index.html",
            "metadata/en-US/full_description.txt",
            "app/src/main/AndroidManifest.xml",
        )
    )
    inputs.files(fileTree("src/main") { include("**/*.kt") })
}

kotlin {
    compilerOptions {
        allWarningsAsErrors = true
    }
}

dependencies {
    constraints {
        add("ksp", libs.kotlin.metadata.jvm)
    }
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.coil.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    implementation(libs.androidx.animation)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.documentfile)
    implementation(libs.zoomable)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.hilt.work)
    implementation(libs.androidx.foundation)
    implementation(libs.androidx.profileinstaller)
    lintChecks(libs.compose.lint.checks)
    testImplementation(libs.androidx.paging.testing)
    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.androidx.exifinterface)
    androidTestImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(platform(libs.androidx.compose.bom))
    debugImplementation(libs.androidx.ui.test.manifest)
    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)
    ksp(libs.androidx.hilt.compiler)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.paging.compose)
    ksp(libs.androidx.room.compiler)
    implementation(libs.kotlinx.serialization.core)
}
