import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// 폰 앱과 PC 프로그램이 함께 쓰는 설정 (서버 주소, 공개 키, 버전)
val app = Properties().apply {
    rootProject.file("../shared/app.properties").inputStream().use { load(it) }
}
// 태그로 빌드하면(APP_VERSION) 그 버전, 아니면 app.properties의 버전
val appVersion: String = System.getenv("APP_VERSION")?.takeIf { it.isNotBlank() } ?: app.getProperty("version")
val appVersionCode: Int = appVersion.split(".").map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
    .let { (it.getOrElse(0) { 0 } * 10000) + (it.getOrElse(1) { 0 } * 100) + it.getOrElse(2) { 0 } }
// GitHub Actions에서 빌드하면 저장소 이름(owner/repo)이 들어가고, 앱이 이 저장소에서 새 버전을 확인한다
val updateRepo: String = System.getenv("GITHUB_REPOSITORY") ?: ""

val signing = Properties().apply {
    val f = rootProject.file("keystore/signing.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.trusttomorrow.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.trusttomorrow.app"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersion
        buildConfigField("String", "SUPABASE_URL", "\"${app.getProperty("supabaseUrl")}\"")
        buildConfigField("String", "SUPABASE_KEY", "\"${app.getProperty("supabaseKey")}\"")
        buildConfigField("String", "UPDATE_REPO", "\"$updateRepo\"")
    }

    signingConfigs {
        create("release") {
            if (signing.getProperty("storeFile") != null) {
                storeFile = rootProject.file(signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests.all { it.systemProperty("cases", rootProject.file("../shared/policy_cases.json").absolutePath) }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
}
