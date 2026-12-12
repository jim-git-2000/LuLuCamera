import java.net.URI

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

val apiBaseUrl = providers.gradleProperty("LULU_API_BASE_URL")
    .orElse("https://api.example.invalid")

val apiBaseUrlLiteral = apiBaseUrl.map { value ->
    val uri = URI(value)
    require(uri.scheme in setOf("https", "http") && !uri.host.isNullOrBlank() && uri.userInfo == null &&
        uri.query == null && uri.fragment == null) { "LULU_API_BASE_URL 必须为不含凭证、查询参数和片段的 HTTP(S) 地址" }
    "\"${value.replace("\\", "\\\\").replace("\"", "\\\"")}\""
}

val releaseStoreFile = providers.environmentVariable("LULU_RELEASE_STORE_FILE")
val releaseStorePassword = providers.environmentVariable("LULU_RELEASE_STORE_PASSWORD")
val releaseKeyAlias = providers.environmentVariable("LULU_RELEASE_KEY_ALIAS")
val releaseKeyPassword = providers.environmentVariable("LULU_RELEASE_KEY_PASSWORD")
val releaseSigningReady = listOf(
    releaseStoreFile,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword,
).all { it.isPresent }

// 原始参考截图保留在工作区。仅将两张运行素材放进 APK。
val runtimeAssets = layout.buildDirectory.dir("generated/luluAssets").get().asFile
val syncLuluCharacters = tasks.register<Sync>("syncLuluCharacters") {
    from(rootProject.file("../assets")) {
        include("characters/lulu_a.png", "characters/lulu_b.png")
    }
    into(runtimeAssets)
}

android {
    namespace = "com.lulucamera.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.lulucamera.app"
        minSdk = 29
        targetSdk = 36
        versionCode = 3
        versionName = "0.3.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "API_BASE_URL", apiBaseUrlLiteral.get())
    }

    signingConfigs {
        if (releaseSigningReady) {
            create("release") {
                storeFile = file(releaseStoreFile.get())
                storePassword = releaseStorePassword.get()
                keyAlias = releaseKeyAlias.get()
                keyPassword = releaseKeyPassword.get()
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = false
            if (releaseSigningReady) signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    sourceSets.getByName("main").assets.srcDir(runtimeAssets)
    androidResources { noCompress += "task" }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources.excludes += setOf("META-INF/LICENSE.md", "META-INF/LICENSE-notice.md")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(syncLuluCharacters) }

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)

    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.mediapipe.tasks.vision)
    implementation(libs.androidx.room.runtime)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.okhttp)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.espresso)
}
