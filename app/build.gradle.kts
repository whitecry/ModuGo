/**
 * 모두고 (ModuGo) - App Module Gradle Build Script
 *
 * 고령층 및 시각장애인을 위한 음성 기반 AI 에이전트 연동 도우미 앱의 빌드 설정 파일입니다.
 * Jetpack Compose, AndroidX 기본 라이브러리 및 온디바이스 LLM(ML Kit GenAI Prompt API)
 * 의존성을 관리합니다.
 */
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "kr.ai.ngg.modugo"
    compileSdk = 36

    defaultConfig {
        applicationId = "kr.ai.ngg.modugo"
        minSdk = 26 // Android 8.0 Oreo 이상 (NotificationChannel, Autofill/IME 호환)
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            // R8 코드 난독화/축소, 미사용 리소스 제거 및 proguard-rules.pro의 로그 제거 규칙 적용
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    kotlinOptions {
        jvmTarget = "11"
    }

    buildFeatures {
        compose = true
        // BuildConfig.DEBUG 플래그를 사용한 디버그 전용 로깅 분기를 위해 활성화
        buildConfig = true
    }
}

dependencies {
    // ── AndroidX Core / UI / Lifecycle ──
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.appcompat)

    // ── 온디바이스 AI (Gemini Nano) ──
    // ML Kit GenAI Prompt API: STT 원문에서 추임새 제거 및 공공 증명서 용어 정규화 수행
    implementation("com.google.mlkit:genai-prompt:1.0.0-beta1")
    // Guava ListenableFuture를 Kotlin Coroutine await()으로 변환하기 위한 어댑터
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-guava:1.11.0")

    // ── Testing ──
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)
}