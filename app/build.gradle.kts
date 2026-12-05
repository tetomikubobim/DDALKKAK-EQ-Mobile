import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 배포 서명: keystore/keystore.properties (저장소에 안 올림 — 키를 잃으면 업데이트를 못 냄, 따로 백업)
val ksFile: File = rootProject.file("keystore/keystore.properties")
val ks = Properties().apply { if (ksFile.exists()) ksFile.inputStream().use { this.load(it) } }

android {
    namespace = "com.ddalkkak.eq"
    compileSdk = 35
    buildToolsVersion = "35.0.1"

    defaultConfig {
        applicationId = "com.ddalkkak.eq"
        minSdk = 29          // DynamicsProcessing(28) · 재생 캡처(29, 컨볼루션 모드)
        targetSdk = 35
        versionCode = 10200      // 주.부.수 → 주*10000 + 부*100 + 수 (올리기만 하면 됨)
        versionName = "1.2.0"
    }
    signingConfigs {
        if (ksFile.exists()) create("release") {
            storeFile = file(ks.getProperty("storeFile"))
            storePassword = ks.getProperty("storePassword")
            keyAlias = ks.getProperty("keyAlias")
            keyPassword = ks.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true          // 안 쓰는 코드·리소스 빼서 용량 줄임
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // 키가 없는 환경(다른 사람이 빌드)이면 디버그 키로
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true; aidl = true }
    testOptions { unitTests.isReturnDefaultValues = true }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    val bom = platform("androidx.compose:compose-bom:2025.01.00")
    implementation(bom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    // Shizuku: 셸 권한 도우미로 재생 소리를 가져옴 (캡처 동의 없이 · 캡처 막은 앱도)
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
