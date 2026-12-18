/**
 * 모두고 (ModuGo) - Speech Intent Classifier & Multi-Operator Router
 *
 * 사용자의 음성 발화(STT)를 전처리(추임새 제거, 공공 증명서 용어 통일)하고,
 * 키워드 기반으로 최적의 연동 채널(SKT 에이닷올 / 카카오 톡톡박사 / KT 이음큐브)과
 * 실행 방식(전화 / 문자 / 앱 / 웹)을 결정 및 실행합니다.
 */
package kr.ai.ngg.modugo

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

/**
 * 의도 분류 및 라우팅 결과를 담는 데이터 모델
 *
 * @property operator 대상 운영사 코드 (`"SKT"`, `"KT"`, `"KAKAO"`)
 * @property operatorName TTS 및 UI 안내에 사용할 한글 서비스명
 * @property refinedText 전처리 및 정제가 완료된 프롬프트 문장
 * @property isPhoneCall 전화 발신(`ACTION_CALL`) 채널 연결 여부
 * @property isSms 문자(`ACTION_SENDTO`) 채널 연결 여부
 * @property phoneNumber 전화/문자 연결 시 사용할 대표 번호 (해당 없으면 `null`)
 */
data class RouteResult(
    val operator: String,
    val operatorName: String,
    val refinedText: String,
    val isPhoneCall: Boolean,
    val isSms: Boolean = false,
    val phoneNumber: String? = null
)

/**
 * 규칙 기반 텍스트 정제, 의도 분류 및 외부 앱/웹 실행을 담당하는 라우터 객체
 */
object IntentRouter {

    private const val KT_EEUMCUBE_URL = "https://ax.kt.com/eeumcube"
    private const val SKT_ADOT_PKG = "com.skt.nugu.apollo"
    private const val KAKAO_TALK_PKG = "com.kakao.talk"
    private const val KAKAO_URL = "https://kakaocorp.com"

    /**
     * 운영사 코드로 접근성 자동 입력/전송 대상 패키지명을 반환합니다.
     * KT 이음큐브는 웹 브라우저로 열리므로 `null`을 반환합니다.
     *
     * @param operator 운영사 코드 (`"SKT"`, `"KAKAO"`, `"KT"`)
     * @return 대상 앱 패키지명 또는 `null`
     */
    fun getTargetPackage(operator: String): String? = when (operator) {
        "SKT" -> SKT_ADOT_PKG
        "KAKAO" -> KAKAO_TALK_PKG
        else -> null
    }

    /**
     * 공공 증명서 관련 발화에서 "출력/인쇄/뽑아" 표현을 "발급"으로 통일합니다.
     * (고령층 사용자가 자주 쓰는 표현을 표준 행정 용어로 정규화하여 AI 인식률 향상)
     *
     * 예: `"주민등록등본 출력해줘"` -> `"주민등록등본 발급해줘"`
     */
    fun normalizeCertificateTerms(text: String): String {
        val isCertificate = text.contains(Regex("등본|초본|증명서|가족관계|주민등록"))
        if (!isCertificate) return text
        return text
            .replace(Regex("출력해\\s*줘|출력해줘|출력하기|출력"), "발급")
            .replace(Regex("인쇄해\\s*줘|인쇄해줘|인쇄하기|인쇄"), "발급")
            .replace(Regex("뽑아\\s*줘|뽑아줘"), "발급해줘")
            .replace(Regex("발급\\s*발급"), "발급")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * STT 원본 텍스트에서 추임새를 제거(기본 규칙 정제)하고,
     * 키워드 우선순위에 따라 대상 운영사 및 실행 채널을 분류합니다.
     *
     * [분류 우선순위]
     * 1. SKT 에이닷올 (앱): 공공 증명서 발급 (등본/초본/가족관계 등)
     * 2. SKT 에이닷올 (앱): KTX/기차 예매·결제 (명시적으로 '전화'를 말하면 전화로 분기)
     * 3. SKT 에이닷올 (전화/문자/앱): 전화 대행, 병원, 상담 등
     * 4. 카카오 톡톡박사 (앱): 식당/공공시설 예약, 한글(HWP) 문서 편집
     * 5. KT 이음큐브 (웹): 부동산(직방), 금융(딥서치), 쇼핑(무신사), 수학(콴다) 및 기본값(Fallback)
     *
     * @param rawSpeech 음성 인식(STT)으로 수집된 원문
     * @return 분류된 [RouteResult]
     */
    fun refineAndClassify(rawSpeech: String): RouteResult {
        val baseCleaned = rawSpeech
            .replace(Regex("^(어+|음+|그+|아+|저기|있잖아|그니까|그러니까|잠깐만|뭐냐|뭐더라|어떻게|혹시)[,.\\s]*"), "")
            .replace(Regex("\\b(어+|음+|그+|저기|있잖아|좀|막|그니까|그러니까)\\b"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifEmpty { rawSpeech.trim() }

        val cleaned = normalizeCertificateTerms(baseCleaned)

        // 명시적으로 화면/문자 채널을 요구하면 전화 발신으로 빠지지 않도록 제외 플래그 계산
        val wantsScreen = rawSpeech.contains(Regex("앱|웹|화면|글|채팅"))
        val wantsSms = rawSpeech.contains(Regex("문자|메시지|sms|SMS"))
        val wantsCall = !wantsScreen && !wantsSms &&
                rawSpeech.contains(Regex("전화|대신\\s*걸|전화\\s*대행|통화|상담|고객센터"))

        return when {
            // [1] SKT 에이닷올: 공공 증명서 발급(등본/초본 등)
            rawSpeech.contains(Regex("등본|초본|증명서|가족관계|주민등록")) -> {
                RouteResult(
                    operator = "SKT",
                    operatorName = "SKT 에이닷올",
                    refinedText = cleaned,
                    isPhoneCall = false,
                    isSms = false,
                    phoneNumber = "15321000"
                )
            }

            // [2] SKT 에이닷올 (앱): KTX / 기차 예매·결제 ("기차 예매 (BETA)" 메뉴 진입)
            rawSpeech.contains(Regex("KTX|ktx|기차|코레일")) -> {
                RouteResult(
                    operator = "SKT",
                    operatorName = "SKT 에이닷올",
                    refinedText = cleaned,
                    isPhoneCall = wantsCall,
                    isSms = wantsSms,
                    phoneNumber = "15321000"
                )
            }

            // [3] SKT 에이닷올: 전화 대신 걸기(SKT), 식당 전화 대행, 병원 예약
            wantsCall || rawSpeech.contains(Regex("병원|전화\\s*예약")) -> {
                val useCall = !wantsScreen && !wantsSms &&
                        rawSpeech.contains(Regex("전화|대신\\s*걸|전화\\s*대행|통화|병원|상담|고객센터"))
                RouteResult(
                    operator = "SKT",
                    operatorName = "SKT 에이닷올",
                    refinedText = cleaned,
                    isPhoneCall = useCall,
                    isSms = wantsSms,
                    phoneNumber = "15321000"
                )
            }

            // [4] 카카오 톡톡박사: 식당 예약 화면 연동, 공공시설 예약, 한글(HWP) 문서 편집
            rawSpeech.contains(
                Regex("표|예매|결제|알림|카톡|공공시설|도서관|체육관|한글|HWP|hwp|문서\\s*편집|식당\\s*예약")
            ) -> {
                RouteResult(
                    operator = "KAKAO",
                    operatorName = "카카오 톡톡박사",
                    refinedText = cleaned,
                    isPhoneCall = false,
                    isSms = false
                )
            }

            // [5] KT 이음큐브: 부동산(직방), 금융(딥서치), 의류/쇼핑(무신사), 수학 문제(콴다)
            rawSpeech.contains(
                Regex("부동산|매물|아파트|전세|월세|직방|금융|주식|투자|금리|딥서치|의류|옷|쇼핑|무신사|수학|문제\\s*풀이|콴다")
            ) -> {
                RouteResult(
                    operator = "KT",
                    operatorName = "KT 이음큐브",
                    refinedText = cleaned,
                    isPhoneCall = false,
                    isSms = wantsSms,
                    phoneNumber = "100"
                )
            }

            // [기본값] 매칭되지 않는 일반 발화는 KT 이음큐브로 폴백
            else -> {
                RouteResult(
                    operator = "KT",
                    operatorName = "KT 이음큐브",
                    refinedText = cleaned,
                    isPhoneCall = wantsCall,
                    isSms = wantsSms,
                    phoneNumber = "100"
                )
            }
        }
    }

    /**
     * [RouteResult]에 따라 전화, 문자, 외부 앱 또는 웹 브라우저를 실행합니다.
     *
     * 앱/웹 채널 실행 시에는 클립보드 백업과 [ModuGoStateManager] 대기 상태 저장을 먼저 수행하여
     * 접근성 서비스 또는 IME 자동 주입으로 이어질 수 있도록 준비합니다.
     *
     * @param context 실행 컨텍스트 (Activity 또는 Service)
     * @param result [refineAndClassify]에서 산출된 라우팅 결과
     */
    fun executeRoute(context: Context, result: RouteResult) {
        // 1) 전화 채널 우선 연결 (토스트 안내 멘트 포함)
        if (result.isPhoneCall && !result.phoneNumber.isNullOrEmpty()) {
            val callIntent = Intent(Intent.ACTION_CALL, Uri.parse("tel:${result.phoneNumber}")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                Toast.makeText(
                    context,
                    "${result.operatorName}(${result.phoneNumber})로 전화를 겁니다.",
                    Toast.LENGTH_LONG
                ).show()
                context.startActivity(callIntent)
                ModuGoStateManager.currentState = AgentState.DELEGATED_TO_TARGET_AI
            } catch (_: Exception) {
                Toast.makeText(context, "전화 발신 권한이 필요합니다.", Toast.LENGTH_SHORT).show()
            }
            return
        }

        // 2) 문자(SMS) 채널 연결
        if (result.isSms && !result.phoneNumber.isNullOrEmpty()) {
            val smsIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${result.phoneNumber}")).apply {
                putExtra("sms_body", result.refinedText)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                Toast.makeText(
                    context,
                    "${result.operatorName} 문자 화면을 엽니다.",
                    Toast.LENGTH_SHORT
                ).show()
                context.startActivity(smsIntent)
                ModuGoStateManager.currentState = AgentState.DELEGATED_TO_TARGET_AI
            } catch (_: Exception) {
                Toast.makeText(context, "문자 앱을 열 수 없습니다.", Toast.LENGTH_SHORT).show()
            }
            return
        }

        // 3) 앱/웹 채널: 클립보드 백업 복사 + IME 자동 입력 대기 상태 등록
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("ModuGoPrompt", result.refinedText)
        clipboard.setPrimaryClip(clip)

        ModuGoStateManager.targetOperator = result.operator
        ModuGoStateManager.pendingPromptText = result.refinedText
        ModuGoStateManager.pendingCreatedAt = System.currentTimeMillis()
        ModuGoStateManager.currentState = AgentState.ROUTING_AND_INJECTING

        // KT는 웹 전용으로 즉시 브라우저 실행
        if (result.operator == "KT") {
            openWeb(context, KT_EEUMCUBE_URL)
            return
        }

        // SKT 에이닷올 미설치 시 브라우저 대신 카카오 톡톡박사로 자동 폴백
        if (result.operator == "SKT") {
            val sktLaunchIntent = context.packageManager.getLaunchIntentForPackage(SKT_ADOT_PKG)
            if (sktLaunchIntent != null) {
                sktLaunchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                context.startActivity(sktLaunchIntent)
                return
            }

            Toast.makeText(context, "에이닷올 앱이 없어 카카오 톡톡박사로 연결합니다.", Toast.LENGTH_SHORT).show()
            ModuGoStateManager.targetOperator = "KAKAO"
            val kakaoLaunchIntent = context.packageManager.getLaunchIntentForPackage(KAKAO_TALK_PKG)
            if (kakaoLaunchIntent != null) {
                kakaoLaunchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                context.startActivity(kakaoLaunchIntent)
            } else {
                openWeb(context, KAKAO_URL)
            }
            return
        }

        // KAKAO: 카카오톡 앱 우선 실행, 미설치 시 웹 폴백
        val kakaoLaunchIntent = context.packageManager.getLaunchIntentForPackage(KAKAO_TALK_PKG)
        if (kakaoLaunchIntent != null) {
            kakaoLaunchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            context.startActivity(kakaoLaunchIntent)
        } else {
            openWeb(context, KAKAO_URL)
        }
    }

    private fun openWeb(context: Context, url: String) {
        val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(webIntent)
        } catch (_: Exception) {
            Toast.makeText(context, "웹 브라우저를 열 수 없습니다.", Toast.LENGTH_SHORT).show()
        }
    }
}