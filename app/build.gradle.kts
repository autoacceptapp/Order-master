import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.roborazzi)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
}

android {
  namespace = "com.example"
  compileSdk = 36

  defaultConfig {
    applicationId = "com.aistudio.smarttext.wkjm"
    minSdk = 24
    targetSdk = 36

    val versionMajor = project.findProperty("VERSION_MAJOR")?.toString()?.toIntOrNull() ?: 1
    val versionMinor = project.findProperty("VERSION_MINOR")?.toString()?.toIntOrNull() ?: 0
    val versionPatch = project.findProperty("VERSION_PATCH")?.toString()?.toIntOrNull() ?: 2

    val defaultVersionName = project.findProperty("VERSION_NAME")?.toString()
        ?: "$versionMajor.$versionMinor.$versionPatch"

    val baseVersionCode = project.findProperty("BASE_VERSION_CODE")?.toString()?.toIntOrNull() ?: 102

    val appVersionCode = project.findProperty("VERSION_CODE")?.toString()?.toIntOrNull()
        ?: project.findProperty("versionCode")?.toString()?.toIntOrNull()
        ?: System.getenv("VERSION_CODE")?.toIntOrNull()
        ?: baseVersionCode

    val appVersionName = project.findProperty("VERSION_NAME")?.toString()
        ?: project.findProperty("versionName")?.toString()
        ?: System.getenv("VERSION_NAME")
        ?: defaultVersionName

    versionCode = appVersionCode
    versionName = appVersionName

    buildConfigField("String", "APP_VERSION_NAME", "\"$appVersionName\"")
    buildConfigField("int", "APP_VERSION_CODE", "$appVersionCode")

    val fallbackApiKey = project.findProperty("FIREBASE_FALLBACK_API_KEY")?.toString()
        ?: System.getenv("FIREBASE_FALLBACK_API_KEY")
        ?: ""
    buildConfigField("String", "FIREBASE_FALLBACK_API_KEY", "\"$fallbackApiKey\"")

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  signingConfigs {
    create("debugConfig") {
      val debugStore = listOf(
        file("${rootDir}/debug.keystore"),
        file("${rootDir}/app/debug.keystore"),
        file("${rootDir}/app/release.jks"),
        file("release.jks"),
        file("${rootDir}/release.jks")
      ).firstOrNull { it.exists() && it.length() > 0 } ?: file("${rootDir}/debug.keystore")
      storeFile = debugStore
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }

    create("release") {
      val releaseKeystore = listOf(
        file("release.jks"),
        file("${rootDir}/app/release.jks"),
        file("${rootDir}/release.jks"),
        file("${rootDir}/debug.keystore"),
        file("${rootDir}/app/debug.keystore")
      ).firstOrNull { it.exists() && it.length() > 0 }

      val envStorePass = System.getenv("KEYSTORE_PASSWORD")?.trim()?.takeIf { it.isNotEmpty() }
        ?: System.getenv("STORE_PASSWORD")?.trim()?.takeIf { it.isNotEmpty() }
      val envKeyAlias = System.getenv("KEY_ALIAS")?.trim()?.takeIf { it.isNotEmpty() }
      val envKeyPass = System.getenv("KEY_PASSWORD")?.trim()?.takeIf { it.isNotEmpty() }
        ?: envStorePass

      if (releaseKeystore != null) {
        storeFile = releaseKeystore
        storePassword = envStorePass ?: "android"
        keyAlias = envKeyAlias ?: "androiddebugkey"
        keyPassword = envKeyPass ?: "android"
      } else {
        val fallbackStore = listOf(
          file("${rootDir}/debug.keystore"),
          file("${rootDir}/app/debug.keystore"),
          file("${rootDir}/app/release.jks"),
          file("release.jks")
        ).firstOrNull { it.exists() && it.length() > 0 } ?: file("${rootDir}/debug.keystore")
        storeFile = fallbackStore
        storePassword = "android"
        keyAlias = "androiddebugkey"
        keyPassword = "android"
      }
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      val hasReleaseKeystore = listOf(
        file("release.jks"),
        file("${rootDir}/app/release.jks"),
        file("${rootDir}/release.jks"),
        file("${rootDir}/debug.keystore"),
        file("${rootDir}/app/debug.keystore")
      ).any { it.exists() && it.length() > 0 }

      signingConfig = if (hasReleaseKeystore) {
        signingConfigs.getByName("release")
      } else {
        signingConfigs.getByName("debugConfig")
      }
    }
    debug { signingConfig = signingConfigs.getByName("debugConfig") }
  }

  lint {
    checkReleaseBuilds = false
    abortOnError = false
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      all {
        it.systemProperty("robolectric.offline", "true")
        it.systemProperty("robolectric.dependency.dir", "/home/appuser/.m2/repository/org/robolectric/android-all-instrumented/16-robolectric-13921718-i7")
      }
    }
  }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
  ignoreList.add("FIREBASE_FALLBACK_API_KEY")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

configurations.all {
    exclude(group = "androidx.privacysandbox.ads")
}

dependencies {
  // Core Android & View Architecture
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.activity.ktx)
  implementation(libs.androidx.appcompat)
  implementation(libs.androidx.lifecycle.runtime.ktx)

  // Jetpack Compose
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)

  // Local persistence & utilities
  implementation(libs.zxing.core)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  ksp(libs.androidx.room.compiler)

  // Firebase App Check, Firestore, Auth & BoM
  implementation(platform(libs.firebase.bom))
  implementation(libs.firebase.firestore)
  // Direct Firebase Firestore SDK implementation
  implementation(libs.firebase.auth.ktx)
  implementation(libs.firebase.appcheck.playintegrity)
  debugImplementation(libs.firebase.appcheck.debug)

  // Google Credential Manager & Identity
  implementation(libs.androidx.credentials)
  implementation(libs.androidx.credentials.play.services.auth)
  implementation(libs.googleid)

  // Coroutines
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)

  // Google Mobile Ads (AdMob)
  implementation("com.google.android.gms:play-services-ads:23.1.0") {
    exclude(group = "androidx.privacysandbox.ads")
  }

  // Unit Testing & Robolectric
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.junit.rule)

  // Android Instrumentation Testing
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
}
