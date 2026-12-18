# ==============================================================================
# 모두고 (ModuGo) - ProGuard / R8 Optimization Rules
#
# Release 빌드(`isMinifyEnabled = true`) 시 적용되는 난독화 및 최적화 규칙입니다.
# 시스템 바인딩이 필요한 핵심 컴포넌트와 온디바이스 AI 라이브러리의 런타임 안정성을 보장합니다.
# ==============================================================================

# 1. 릴리즈 빌드 시 모든 android.util.Log 호출을 바이트코드에서 완전히 제거
#    - 개인정보 및 발화 원문(STT) 유출 방지, APK 용량/성능 최적화 목적
#    - 주의: 릴리즈 환경에서 예외 추적이 필요할 경우 별도 크래시 리포터 연동이 권장됩니다.
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
}

# 2. Android OS / Manifest에서 리플렉션으로 바인딩되는 핵심 서비스 보존
-keep class kr.ai.ngg.modugo.ModuGoSendAccessibilityService { *; }
-keep class kr.ai.ngg.modugo.ModuGoImeService { *; }
-keep class kr.ai.ngg.modugo.VoiceWakeOverlayService { *; }

# 3. ML Kit GenAI Prompt API (Gemini Nano) 내부 클래스 및 멤버 보존
-keep class com.google.mlkit.genai.** { *; }