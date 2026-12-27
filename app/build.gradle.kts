import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "top.kdh2b.battping"
    compileSdk = 35

    defaultConfig {
        applicationId = "top.kdh2b.battping"
        // Updater 의 longVersionCode 가 API 28 이상.
        minSdk = 28
        targetSdk = 35
        versionCode = 2
        versionName = "0.1.1"
        buildConfigField("String", "UPDATE_URL", "\"https://github.com/kdh2b/battping/releases/latest/download/latest.json\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // 서명 키는 저장소 밖에 둔다. 환경 변수 BATTPING_SIGNING(keystore.properties 경로)이 없으면 릴리스는 서명 없이 만들어진다(직접 빌드할 때는 자기 키로 서명).
    val signProps = Properties().apply {
        val f = System.getenv("BATTPING_SIGNING")?.let { File(it) }
        if (f != null && f.exists()) f.inputStream().use { load(it) }
    }
    signingConfigs {
        if (signProps.getProperty("storeFile") != null) {
            create("kdh") {
                storeFile = File(signProps.getProperty("storeFile"))
                storePassword = signProps.getProperty("storePassword")
                keyAlias = signProps.getProperty("keyAlias")
                keyPassword = signProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("kdh")
        }
        debug {
            signingConfigs.findByName("kdh")?.let { signingConfig = it }
            applicationIdSuffix = ".dev"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    sourceSets["main"].java.srcDir("src/main/kotlin")
    sourceSets["test"].java.srcDir("src/test/kotlin")
    buildFeatures { buildConfig = true }
    testOptions { unitTests.isReturnDefaultValues = true }
    lint { disable += setOf("ExpiredTargetSdkVersion") }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
