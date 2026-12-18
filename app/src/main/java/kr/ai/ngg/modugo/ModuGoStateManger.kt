/**
 * 모두고 (ModuGo) - Global Agent State Machine & Cross-Component Event Bus
 *
 * [주의] 파일명은 `ModuGoStateManger.kt`이나, 실제 선언된 싱글톤 객체명은 `ModuGoStateManager`입니다.
 * Activity, Foreground Service, IME, AccessibilityService 간의 상태 동기화 및
 * 비동기 콜백 전달을 담당합니다.
 */
package kr.ai.ngg.modugo

/**
 * 모두고 음성 에이전트의 전체 생명주기 상태 정의
 */
enum class AgentState {
    /** 기본 대기 상태: 호출어('모두야 가자') 감지 대기 중 */
    IDLE_WAKE_LISTENING,

    /** 명령 인식 상태: 호출어 감지 후 사용자 발화(STT)를 수집 중 */
    ACTIVE_STT_LISTENING,

    /** 라우팅 및 주입 대기 상태: 타깃 앱/웹 실행 후 텍스트 자동 입력을 준비 중 */
    ROUTING_AND_INJECTING,

    /** 위임 완료 상태: 타깃 AI 앱 또는 전화/문자 채널로 제어권이 넘어간 상태 (피드백 버튼 노출) */
    DELEGATED_TO_TARGET_AI
}

/**
 * 컴포넌트 간 공유 상태 및 이벤트 콜백을 관리하는 싱글톤 객체
 */
object ModuGoStateManager {

    /** 현재 에이전트의 동작 상태 */
    var currentState: AgentState = AgentState.IDLE_WAKE_LISTENING

    /** 현재 라우팅 대상 운영사 코드 ("SKT", "KT", "KAKAO" 또는 null) */
    var targetOperator: String? = null

    /** 타깃 입력창에 주입 대기 중인 정제 프롬프트 텍스트 */
    var pendingPromptText: String? = null

    /** [pendingPromptText]가 생성된 시각(Epoch ms). 오래된 문장의 오입력을 방지하기 위해 사용 */
    var pendingCreatedAt: Long = 0L

    /** 현재 '모두고 쉬운 키보드(IME)'가 화면에 표시 중인지 여부 */
    var isImeVisible: Boolean = false

    // ── 컴포넌트 간 통신용 콜백 ──

    /** IME 키보드 등에서 음성 재호출(액티브 STT)을 요청할 때 호출 */
    var onRequestVoiceIntervention: (() -> Unit)? = null

    /**
     * [NanoRefineActivity]에서 Gemini Nano 문장 정제가 완료되었을 때 호출
     * @param rawSpeech STT 원본 발화 텍스트
     * @param refinedText 최종 정제된 텍스트 (Nano 또는 기본 규칙 정제 결과)
     * @param usedNano Gemini Nano 모델이 실제로 사용되었는지 여부
     */
    var onNanoRefineCompleted: ((rawSpeech: String, refinedText: String, usedNano: Boolean) -> Unit)? = null

    /** IME 키보드의 표시/숨김 상태가 바뀔 때 오버레이 배지 위치 조정을 위해 호출 */
    var onImeVisibilityChanged: ((isVisible: Boolean) -> Unit)? = null

    /** 웹 기반 AI 서비스(KT 이음큐브 등) 연동 시 자동 입력을 허용할 주요 브라우저 패키지 목록 */
    private val ALLOWED_BROWSERS = setOf(
        "com.android.chrome",
        "com.sec.android.app.sbrowser",
        "com.naver.whale",
        "org.mozilla.firefox"
    )

    /**
     * 현재 포커스된 앱 패키지가 [targetOperator]에 대응하는 유효한 타깃인지 검증합니다.
     *
     * @param pkg 검사할 포그라운드/입력창 패키지명
     * @return 자동 입력 또는 전송 버튼 클릭을 허용해도 되는 패키지이면 `true`
     */
    fun isTargetPackage(pkg: String?): Boolean {
        if (pkg.isNullOrBlank()) return false
        return when (targetOperator) {
            "SKT" -> pkg == "com.skt.nugu.apollo" || pkg in ALLOWED_BROWSERS
            "KAKAO" -> pkg == "com.kakao.talk" || pkg in ALLOWED_BROWSERS
            "KT" -> pkg in ALLOWED_BROWSERS // KT 이음큐브는 웹 전용
            else -> false
        }
    }

    /**
     * 대기 중인 프롬프트([pendingPromptText])가 유효 시간 내에 있는지 확인합니다.
     *
     * @param maxAgeMs 최대 유효 시간(밀리초). 기본값 30초(`30_000L`)
     * @return 텍스트가 비어 있지 않고 [maxAgeMs] 이내에 생성되었으면 `true`
     */
    fun isPendingValid(maxAgeMs: Long = 30_000L): Boolean {
        return !pendingPromptText.isNullOrBlank() &&
                (System.currentTimeMillis() - pendingCreatedAt) <= maxAgeMs
    }

    /**
     * 모든 라우팅 및 대기 상태를 초기화하고 기본 대기 상태([AgentState.IDLE_WAKE_LISTENING])로 복귀합니다.
     */
    fun resetToIdle() {
        currentState = AgentState.IDLE_WAKE_LISTENING
        targetOperator = null
        pendingPromptText = null
        pendingCreatedAt = 0L
    }
}