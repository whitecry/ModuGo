/**
 * 모두고 (ModuGo) - Foreground Voice Wake-Up & Floating Overlay Service
 *
 * 백그라운드에서 상시 대기하며 호출어('모두야 가자')를 감지하고,
 * 사용자 발화(STT) → 온디바이스 AI 정제([NanoRefineActivity]) → 의도 라우팅([IntentRouter]) →
 * 자동 입력/전송([ModuGoSendAccessibilityService] / [ModuGoImeService])의
 * 전체 음성 파이프라인을 오케스트레이션하는 핵심 포그라운드 서비스입니다.
 *
 * [포함 UI 컴포넌트]
 * 1. 플로팅 배지 (`badgeContainer`): 상태별 색상/문구 변경 및 키보드 표시 시 우측 상단 자동 이동
 *    - 대기 상태에서 길게 누르면 [MainActivity]로 복귀
 *    - 말소리 시작(onBeginningOfSpeech) 시 '🟡 확인 중...' 표시로 즉각적인 시각 피드백 제공
 * 2. 확장 패널 (`expandedPanel`): 실시간 음성 파형([VoiceWaveformView]), 엔진 배지, 인식 결과 텍스트,
 *    4x2 퀵 버튼(전화, KTX, 식당, 증명서, 부동산, 쇼핑, 병원, 피드백) 표시
 *    - 단어만 말해도 버튼 눌림 애니메이션과 함께 즉시 실행
 * 3. 피드백 수집 (👍/👎): 타깃 앱 위임 상태에서 긍정 카운트 또는 음성 불편 사항 로컬 저장([FeedbackStore])
 * 4. 상단 알림 (`buildNotification`): 터치 시 [MainActivity] 실행 (`PendingIntent` 연결)
 *
 * [호출어 인식 파이프라인 - SpeechRecognizer 단독 Warm-up]
 * - AudioRecord VAD 전환 시 발생하는 마이크 오픈 지연(앞부분 "모두야" 잘림)을 없애기 위해
 *   사전 생성(Warm-up)된 단일 SpeechRecognizer 인스턴스를 재사용합니다.
 * - ERROR_NO_MATCH(7) 등 단순 무음/미일치 시 인스턴스를 파괴하지 않고 200ms 뒤 즉시 재시작합니다.
 * - IDLE 전환 직후 들어오는 잔여 ERROR_CLIENT(5) 콜백은 무시해 불필요한 재생성을 방지합니다.
 * - EXTRA_PREFER_OFFLINE = true로 기기 내 한국어 오프라인 음성 데이터를 우선 사용합니다.
 * - 호출어 정규식은 단독 "모두야"(성급 진입 방지)를 제외하고, 첫 시작 유사 발음(모/오/보/무/어/머/노/도)
 *   + 중간 0~3자(공백 포함) + '가자/하자'("모두 약하자" 연음 오인식 포함)로 구성합니다.
 */
package kr.ai.ngg.modugo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import java.util.Locale
import kotlin.math.sin

class VoiceWakeOverlayService : Service(), TextToSpeech.OnInitListener {

    private enum class RecognizerMode {
        IDLE,
        PASSIVE_WAKE,
        ACTIVE_COMMAND,
        VOICE_FEEDBACK
    }

    private lateinit var windowManager: WindowManager

    // ── 플로팅 배지 오버레이 뷰 ──
    private lateinit var badgeContainer: LinearLayout
    private lateinit var badgeStatusText: TextView
    private lateinit var btnThumbUp: TextView
    private lateinit var btnThumbDown: TextView
    private lateinit var badgeParams: WindowManager.LayoutParams

    // ── 중앙 확장 패널(STT/파형 안내 + 4x2 퀵 버튼) 오버레이 뷰 ──
    private lateinit var expandedPanel: LinearLayout
    private lateinit var waveformView: VoiceWaveformView
    private lateinit var statusTextView: TextView
    private lateinit var engineBadgeText: TextView
    private lateinit var quickGridContainer: LinearLayout
    private val quickChipViews = mutableMapOf<String, TextView>()

    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var currentMode: RecognizerMode = RecognizerMode.IDLE
    private var tts: TextToSpeech? = null

    /** 패시브 대기 중 말소리 시작이 감지되어 호출어 판별 중인지 여부 ('🟡 확인 중...' 배지 표시용) */
    private var isSpeechDetected = false

    /** 현재 액티브 명령 또는 피드백 STT 세션 진행 여부 */
    private var isListeningActive = false

    /** 현재 세션이 음성 피드백 수집 모드인지 여부 */
    private var isFeedbackListening = false

    /** 퀵 버튼 클릭 또는 키워드 매칭으로 즉시 실행이 트리거되었는지 여부 */
    private var isQuickCommandTriggered = false

    /** 비동기 STT/TTS 콜백 역전 및 중복 처리를 방지하기 위한 단조 증가 세션 ID */
    private var activeSessionId = 0

    /** 연속 시스템/바인딩 에러 시 점진적 백오프 계산용 카운터 */
    private var consecutiveErrorCount = 0

    /** 직전 TTS 발화가 끝난 뒤 실행할 후속 액션 (예: TTS 완료 후 마이크 오픈) */
    private var onTtsDoneAction: (() -> Unit)? = null

    // ── 피드백 기록용 직전 라우팅 컨텍스트 ──
    private var lastRouteOperator: String = "KT"
    private var lastRefinedText: String = ""

    /** 음성 인식창 4x2 퀵 버튼 항목 정의 */
    private data class QuickChipItem(
        val key: String,
        val label: String,
        val prompt: String,
        val keywords: Regex
    )

    private val quickChipItems = listOf(
        QuickChipItem("phone", "📞\n전화", "전화 대신 걸어줘", Regex("전화")),
        QuickChipItem("ktx", "🚄\nKTX", "KTX 예매해줘", Regex("KTX|ktx|기차|케이티엑스")),
        QuickChipItem("restaurant", "🍽️\n식당", "식당 예약해줘", Regex("식당|밥")),
        QuickChipItem("cert", "📄\n증명서", "주민등록등본 발급해줘", Regex("증명서|등본|초본")),
        QuickChipItem("estate", "🏠\n부동산", "부동산 매물 찾아줘", Regex("부동산|아파트|매물")),
        QuickChipItem("shopping", "👕\n쇼핑", "의류 쇼핑 검색해줘", Regex("쇼핑|옷|의류")),
        QuickChipItem("hospital", "🏥\n병원", "병원 예약해줘", Regex("병원|진료")),
        QuickChipItem("feedback", "💬\n피드백", "__FEEDBACK__", Regex("피드백|의견|불편"))
    )

    companion object {
        private const val TAG = "ModuGoWake"
        private const val CHANNEL_ID = "modugo_voice_channel"
        private const val NOTIFICATION_ID = 1001
        private const val KAKAO_TOKTOK_ROOM_TITLE = "모두의 AI 톡톡박사"

        /** 명시적 완전 종료 인텐트 액션 */
        const val ACTION_STOP_SERVICE = "kr.ai.ngg.modugo.action.STOP_SERVICE"

        /** 에이닷올 내 KTX 메뉴 자동 클릭용 키워드 */
        private val ADOT_TRAIN_MENU_KEYWORDS = listOf("기차 예매 (BETA)", "기차 예매", "KTX")

        /** 패시브 호출어 재시작 딜레이 (사각지대 최소화) */
        private const val PASSIVE_RETRY_DELAY_MS = 200L

        /**
         * 한국어 호출어 정규식:
         * - "모두 약하자" 같은 연음 오인식(가자 -> 하자) 보완
         * - 첫 글자가 '모'와 유사한 발음(모/오/보/무/어/머/노/도) + 중간 0~3자(공백 포함) + '가자' 또는 '하자'
         * - 단독 "모두야"는 '모두야 가자' 발화 도중 성급하게 열리는 것을 막기 위해 제외
         */
        private val WAKE_WORD_REGEX = Regex(
            "모두고|모두\\s*약하자|모두\\s*가자|어디야\\s*가자|[모오보무어머노도][가-힣\\s]{0,3}(가자|하자)"
        )

        /** 현재 플로팅 배지(음성 도우미) 서비스가 살아 있는지 여부 */
        @Volatile
        var isRunning: Boolean = false
            private set

        /** 서비스 실행/종료 상태가 바뀔 때 UI(MainActivity 등)에 알리는 콜백 */
        var onRunningStateChanged: ((Boolean) -> Unit)? = null

        /** 완전 종료 완료 후 호출될 콜백 */
        var onShutdownComplete: (() -> Unit)? = null

        /** 현재 실행 중인 서비스 인스턴스 (같은 프로세스 내 직접 종료 요청용) */
        @Volatile
        private var currentInstance: VoiceWakeOverlayService? = null

        /**
         * MainActivity에서 직접 종료를 요청할 때 호출합니다.
         * 서비스가 살아 있으면 리소스 정리 후 콜백을 호출하고,
         * 이미 죽어 있으면 즉시 콜백을 호출합니다.
         */
        fun requestShutdown(onComplete: () -> Unit) {
            val service = currentInstance
            if (service == null || !isRunning) {
                isRunning = false
                onComplete()
                return
            }
            onShutdownComplete = onComplete
            service.performFullShutdown()
        }

        /** Debug 빌드에서만 로그를 출력하기 위한 헬퍼 */
        private fun logDebug(msg: String) {
            if (BuildConfig.DEBUG) {
                Log.d(TAG, msg)
            }
        }

        private fun speechErrorToName(error: Int): String = when (error) {
            SpeechRecognizer.ERROR_AUDIO -> "ERROR_AUDIO(3)"
            SpeechRecognizer.ERROR_CLIENT -> "ERROR_CLIENT(5)"
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "ERROR_INSUFFICIENT_PERMISSIONS(9)"
            SpeechRecognizer.ERROR_NETWORK -> "ERROR_NETWORK(2)"
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "ERROR_NETWORK_TIMEOUT(1)"
            SpeechRecognizer.ERROR_NO_MATCH -> "ERROR_NO_MATCH(7)"
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "ERROR_RECOGNIZER_BUSY(8)"
            SpeechRecognizer.ERROR_SERVER -> "ERROR_SERVER(4)"
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "ERROR_SPEECH_TIMEOUT(6)"
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "ERROR_LANGUAGE_NOT_SUPPORTED(12)"
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "ERROR_LANGUAGE_UNAVAILABLE(13)"
            SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "ERROR_SERVER_DISCONNECTED(11)"
            else -> "UNKNOWN($error)"
        }
    }

    private fun Int.dp(): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        this.toFloat(),
        resources.displayMetrics
    ).toInt()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        currentInstance = this
        isRunning = true
        mainHandler.post { onRunningStateChanged?.invoke(true) }

        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        tts = TextToSpeech(this@VoiceWakeOverlayService, this@VoiceWakeOverlayService)

        createNotificationChannel()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                buildNotification(),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                } else {
                    0
                }
            )
        } else {
            startForeground(NOTIFICATION_ID, buildNotification())
        }
        setupOverlayViews()

        // SpeechRecognizer 사전 생성(Warm-up)
        ensureRecognizerReady()

        // IME 키보드 등에서 음성 재호출 요청 시 액티브 STT 시작
        ModuGoStateManager.onRequestVoiceIntervention = {
            mainHandler.post {
                if (isRunning) startActiveCommandListening()
            }
        }

        // 키보드 표시/숨김 시 배지 위치(하단↔상단) 자동 이동
        ModuGoStateManager.onImeVisibilityChanged = {
            mainHandler.post {
                if (isRunning) updateBadgeAppearance()
            }
        }

        // 초기 서비스 안정화 후 패시브 호출어 대기 시작
        mainHandler.postDelayed({
            if (isRunning) startPassiveWakeListening()
        }, 500L)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_SERVICE) {
            logDebug("ACTION_STOP_SERVICE 수신 -> 즉시 완전 종료")
            performFullShutdown()
            return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    override fun onInit(status: Int) {
        if (!isRunning) return
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.KOREAN
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}

                override fun onDone(utteranceId: String?) {
                    mainHandler.post {
                        if (!isRunning) {
                            onTtsDoneAction = null
                            return@post
                        }
                        logDebug("TTS 완료 (utteranceId=$utteranceId)")
                        onTtsDoneAction?.invoke()
                        onTtsDoneAction = null
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    mainHandler.post {
                        if (!isRunning) {
                            onTtsDoneAction = null
                            return@post
                        }
                        logDebug("TTS 에러 (utteranceId=$utteranceId)")
                        onTtsDoneAction?.invoke()
                        onTtsDoneAction = null
                    }
                }
            })
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "모두고 음성 도우미",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    /** 큰 글씨 커스텀 RemoteViews 레이아웃(`notification_modugo.xml`)을 적용한 상시 알림 생성 (터치 시 MainActivity 실행) */
    private fun buildNotification(): Notification {
        val customView = android.widget.RemoteViews(packageName, R.layout.notification_modugo)

        val openMainIntent = Intent(this@VoiceWakeOverlayService, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        val pendingFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this@VoiceWakeOverlayService,
            0,
            openMainIntent,
            pendingFlags
        )

        return NotificationCompat.Builder(this@VoiceWakeOverlayService, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(customView)
            .setCustomBigContentView(customView)
            .setContentIntent(contentPendingIntent)
            .setOngoing(true)
            .build()
    }

    /** [MainActivity]를 최상단 단일 인스턴스로 호출합니다. */
    private fun openMainActivity() {
        val intent = Intent(this@VoiceWakeOverlayService, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        try {
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(
                this@VoiceWakeOverlayService,
                "모두고 화면을 열 수 없습니다.",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    /** 플로팅 배지와 중앙 확장 패널 오버레이 뷰를 생성하고 WindowManager에 부착합니다. */
    private fun setupOverlayViews() {
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        // 1. 플로팅 배지 (평상시: 🟢 모두야 가자 / 감지 시: 🟡 확인 중... / 대화 중: 🔵 대화 중 | 👍 | 👎)
        badgeContainer = LinearLayout(this@VoiceWakeOverlayService).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12.dp(), 8.dp(), 12.dp(), 8.dp())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#2E7D32"))
                cornerRadius = 60f
            }

            badgeStatusText = TextView(context).apply {
                text = "🟢 모두야 가자"
                textSize = 15f
                setTextColor(Color.WHITE)
                setPadding(4.dp(), 2.dp(), 6.dp(), 2.dp())
                setOnClickListener {
                    if (isListeningActive) {
                        stopListening()
                    } else {
                        startActiveCommandListening()
                    }
                }
                // 길게 누르면 대기 상태에서는 MainActivity 실행, 대화/진행 중에는 대기 상태로 강제 리셋
                setOnLongClickListener {
                    if (ModuGoStateManager.currentState == AgentState.IDLE_WAKE_LISTENING) {
                        openMainActivity()
                    } else {
                        ModuGoStateManager.resetToIdle()
                        isSpeechDetected = false
                        updateBadgeAppearance()
                        startPassiveWakeListening()
                    }
                    true
                }
            }
            addView(badgeStatusText)

            btnThumbUp = TextView(context).apply {
                text = "👍"
                textSize = 17f
                visibility = View.GONE
                setPadding(10.dp(), 2.dp(), 6.dp(), 2.dp())
                setOnClickListener {
                    FeedbackStore.recordPositive(this@VoiceWakeOverlayService)
                    Toast.makeText(
                        this@VoiceWakeOverlayService,
                        "좋아요! 의견을 반영하겠습니다.",
                        Toast.LENGTH_SHORT
                    ).show()
                    ModuGoStateManager.resetToIdle()
                    isSpeechDetected = false
                    updateBadgeAppearance()
                    startPassiveWakeListening()
                }
            }
            addView(btnThumbUp)

            btnThumbDown = TextView(context).apply {
                text = "👎"
                textSize = 17f
                visibility = View.GONE
                setPadding(6.dp(), 2.dp(), 6.dp(), 2.dp())
                setOnClickListener {
                    startVoiceFeedbackListening()
                }
            }
            addView(btnThumbDown)
        }

        badgeParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            x = 24
            y = 180
        }

        windowManager.addView(badgeContainer, badgeParams)

        // 2. STT 변환 및 정제 결과 안내 패널 (모두고 브랜드 아이콘 + 실시간 파형 + 4x2 퀵 버튼 포함)
        expandedPanel = LinearLayout(this@VoiceWakeOverlayService).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(20.dp(), 18.dp(), 20.dp(), 18.dp())
            visibility = View.GONE
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EB1A1A1A"))
                cornerRadius = 20.dp().toFloat()
            }

            val appIconView = ImageView(context).apply {
                setImageResource(R.mipmap.ic_launcher)
                layoutParams = LinearLayout.LayoutParams(44.dp(), 44.dp()).apply {
                    bottomMargin = 8.dp()
                }
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            addView(appIconView)

            engineBadgeText = TextView(context).apply {
                text = "🎙️ 듣는 중..."
                textSize = 14f
                setTextColor(Color.parseColor("#E0E0E0"))
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, 8.dp())
            }
            addView(engineBadgeText)

            waveformView = VoiceWaveformView(context).apply {
                layoutParams = LinearLayout.LayoutParams(180.dp(), 44.dp()).apply {
                    bottomMargin = 10.dp()
                }
                visibility = View.VISIBLE
            }
            addView(waveformView)

            statusTextView = TextView(context).apply {
                text = "무엇을 도와드릴까요?"
                textSize = 20f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, 12.dp())
            }
            addView(statusTextView)

            // 4열 x 2행 퀵 버튼 그리드 (아이콘 + 1단어)
            quickGridContainer = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }

            quickChipItems.chunked(4).forEach { rowItems ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = 8.dp() }
                }
                rowItems.forEachIndexed { idx, item ->
                    val chip = TextView(context).apply {
                        text = item.label
                        textSize = 13f
                        setTextColor(Color.WHITE)
                        gravity = Gravity.CENTER
                        setPadding(4.dp(), 10.dp(), 4.dp(), 10.dp())
                        background = createChipBackground(false, item.key == "feedback")
                        layoutParams = LinearLayout.LayoutParams(
                            0,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            1f
                        ).apply {
                            if (idx < 3) marginEnd = 6.dp()
                        }
                        setOnClickListener { triggerQuickChip(item) }
                    }
                    quickChipViews[item.key] = chip
                    row.addView(chip)
                }
                quickGridContainer.addView(row)
            }
            addView(quickGridContainer)
        }

        val panelParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
            x = 0
            y = 0
        }

        windowManager.addView(expandedPanel, panelParams)
    }

    /** 퀵 버튼 상태(기본/눌림/피드백)에 따른 배경 드로어블 생성 */
    private fun createChipBackground(isPressed: Boolean, isFeedback: Boolean): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 14.dp().toFloat()
            when {
                isPressed -> {
                    setColor(Color.parseColor("#1976D2"))
                    setStroke(2.dp(), Color.parseColor("#90CAF9"))
                }
                isFeedback -> {
                    setColor(Color.parseColor("#37474F"))
                    setStroke(1.dp(), Color.parseColor("#78909C"))
                }
                else -> {
                    setColor(Color.parseColor("#2A2A2A"))
                    setStroke(1.dp(), Color.parseColor("#546E7A"))
                }
            }
        }
    }

    /** 모든 퀵 버튼의 크기와 배경 스타일을 기본 상태로 초기화합니다. */
    private fun resetQuickChipStyles() {
        quickChipItems.forEach { item ->
            quickChipViews[item.key]?.apply {
                scaleX = 1f
                scaleY = 1f
                background = createChipBackground(false, item.key == "feedback")
            }
        }
    }

    /** 퀵 버튼 터치 또는 음성 키워드 감지 시 눌림 애니메이션(0.35초) 및 TTS 안내 후 즉시 실행합니다. */
    private fun triggerQuickChip(item: QuickChipItem) {
        if (!isRunning || isQuickCommandTriggered) return
        isQuickCommandTriggered = true
        activeSessionId++
        currentMode = RecognizerMode.IDLE
        isSpeechDetected = false
        cancelRecognizer()

        val chip = quickChipViews[item.key]
        chip?.apply {
            background = createChipBackground(true, item.key == "feedback")
            animate().scaleX(0.92f).scaleY(0.92f).setDuration(120L).start()
        }
        statusTextView.text = "'${item.label.replace("\n", " ")}' 실행합니다!"

        mainHandler.postDelayed({
            if (!isRunning) return@postDelayed
            isListeningActive = false
            isQuickCommandTriggered = false
            waveformView.reset()
            expandedPanel.visibility = View.GONE
            badgeContainer.visibility = View.VISIBLE
            resetQuickChipStyles()

            if (item.prompt == "__FEEDBACK__") {
                ModuGoStateManager.resetToIdle()
                updateBadgeAppearance()
                openMainActivity()
                mainHandler.postDelayed({
                    if (isRunning) startPassiveWakeListening()
                }, 1500L)
            } else {
                val route = IntentRouter.refineAndClassify(item.prompt)
                lastRouteOperator = route.operator
                lastRefinedText = route.refinedText

                val guideMessage = when {
                    route.isPhoneCall ->
                        "${route.operatorName}로 전화를 겁니다. 연결되면 ${route.refinedText} 라고 말씀하세요."
                    route.isSms ->
                        "${route.operatorName} 문자 화면을 엽니다. 내용을 확인하고 보내기를 눌러주세요."
                    item.key == "ktx" ->
                        "에이닷올을 열고 기차 예매 메뉴로 이동합니다."
                    else -> null
                }

                val runAction = {
                    if (isRunning) {
                        IntentRouter.executeRoute(this@VoiceWakeOverlayService, route)
                        lastRouteOperator = ModuGoStateManager.targetOperator.toString()
                        updateBadgeAppearance()

                        val isAccEnabled = ModuGoSendAccessibilityService.instance != null
                        if (!route.isPhoneCall && !route.isSms && isAccEnabled) {
                            val actualOp = ModuGoStateManager.targetOperator.toString()
                            val targetPkg = IntentRouter.getTargetPackage(actualOp)
                            val roomTitle = if (actualOp == "KAKAO") KAKAO_TOKTOK_ROOM_TITLE else null
                            val menuKeywords = if (actualOp == "SKT" && item.key == "ktx") {
                                ADOT_TRAIN_MENU_KEYWORDS
                            } else {
                                null
                            }
                            mainHandler.postDelayed({
                                if (!isRunning) return@postDelayed
                                ModuGoSendAccessibilityService.instance?.injectTextAndSend(
                                    targetPkg = targetPkg,
                                    text = route.refinedText,
                                    autoSend = true,
                                    targetChatRoomTitle = roomTitle,
                                    targetMenuKeywords = menuKeywords
                                )
                            }, 1200L)
                        }

                        mainHandler.postDelayed({
                            if (isRunning) startPassiveWakeListening()
                        }, 1800L)
                    }
                }

                if (guideMessage != null) {
                    speak(guideMessage) { runAction() }
                } else {
                    runAction()
                }
            }
        }, 350L)
    }

    /** 음성 인식 텍스트가 8개 퀵 버튼 키워드 중 하나에 매칭되면 해당 버튼을 반환합니다. */
    private fun matchQuickChip(spoken: String): QuickChipItem? {
        val trimmed = spoken.trim()
        if (trimmed.isEmpty()) return null
        return quickChipItems.firstOrNull { trimmed.contains(it.keywords) }
    }

    /** 현재 [AgentState], 말소리 감지([isSpeechDetected]) 및 키보드 가시성([ModuGoStateManager.isImeVisible])에 따라 배지 UI/위치를 갱신합니다. */
    private fun updateBadgeAppearance() {
        if (!isRunning) return
        val state = ModuGoStateManager.currentState
        val isDelegated = state == AgentState.DELEGATED_TO_TARGET_AI
        val shouldMoveTop = ModuGoStateManager.isImeVisible || isDelegated

        badgeStatusText.text = when {
            isDelegated -> "🔵 대화 중"
            state == AgentState.ACTIVE_STT_LISTENING ->
                if (isFeedbackListening) "🟠 의견 듣는 중..." else "🔴 듣는 중..."
            currentMode == RecognizerMode.PASSIVE_WAKE && isSpeechDetected -> "🟡 확인 중..."
            else -> "🟢 모두야 가자"
        }

        val showFeedback = isDelegated
        btnThumbUp.visibility = if (showFeedback) View.VISIBLE else View.GONE
        btnThumbDown.visibility = if (showFeedback) View.VISIBLE else View.GONE

        val bgColor = when {
            isDelegated -> "#1565C0"
            state == AgentState.ACTIVE_STT_LISTENING ->
                if (isFeedbackListening) "#EF6C00" else "#C62828"
            currentMode == RecognizerMode.PASSIVE_WAKE && isSpeechDetected -> "#F9A825"
            else -> "#2E7D32"
        }
        badgeContainer.background = GradientDrawable().apply {
            setColor(Color.parseColor(bgColor))
            cornerRadius = 60f
        }

        // 키보드가 올라오거나 외부 AI 앱 대화 중에는 입력란을 가리지 않도록 우측 상단으로 이동
        badgeParams.gravity = if (shouldMoveTop) {
            Gravity.TOP or Gravity.END
        } else {
            Gravity.BOTTOM or Gravity.END
        }
        badgeParams.x = 24
        badgeParams.y = if (shouldMoveTop) 140 else 180

        try {
            windowManager.updateViewLayout(badgeContainer, badgeParams)
        } catch (_: Exception) {
        }
    }

    /** 한국어 음성 인식 오인식 패턴("모약 가자", "모 가자", "모두 약하자" 등)까지 고려한 호출어 매칭 */
    private fun isWakeWord(text: String): Boolean {
        return text.contains(WAKE_WORD_REGEX)
    }

    // =========================================================================
    // SpeechRecognizer 사전 준비(Warm-up) & 단일 리스너 재사용
    // =========================================================================
    private fun ensureRecognizerReady() {
        if (!isRunning) return
        if (speechRecognizer != null) return

        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this@VoiceWakeOverlayService).apply {
            setRecognitionListener(sharedRecognitionListener)
        }
        logDebug("SpeechRecognizer 사전 준비(Warm-up) 완료")
    }

    private fun cancelRecognizer() {
        try {
            speechRecognizer?.cancel()
        } catch (_: Exception) {
        }
    }

    private fun recreateRecognizer() {
        destroyRecognizer()
        ensureRecognizerReady()
    }

    private val sharedRecognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            if (!isRunning) return
            consecutiveErrorCount = 0
            logDebug("마이크 준비됨 mode=$currentMode (session=$activeSessionId)")
            updateBadgeAppearance()
        }

        override fun onBeginningOfSpeech() {
            if (!isRunning) return
            logDebug("음성 시작 감지(onBeginningOfSpeech) mode=$currentMode")
            if (currentMode == RecognizerMode.PASSIVE_WAKE && !isSpeechDetected) {
                isSpeechDetected = true
                updateBadgeAppearance()
            }
        }

        override fun onRmsChanged(rmsdB: Float) {
            if (!isRunning) return
            if (currentMode == RecognizerMode.ACTIVE_COMMAND || currentMode == RecognizerMode.VOICE_FEEDBACK) {
                waveformView.updateAmplitude(rmsdB)
            }
        }

        override fun onBufferReceived(buffer: ByteArray?) {}

        override fun onEndOfSpeech() {
            if (!isRunning) return
            logDebug("음성 종료 감지(onEndOfSpeech) mode=$currentMode")
        }

        override fun onError(error: Int) {
            if (!isRunning) return
            val mode = currentMode

            // 이미 IDLE로 전환된 직후(cancelRecognizer() 직후) 들어오는 잔여 에러 콜백은 무시
            if (mode == RecognizerMode.IDLE) {
                logDebug("STT 잔여 에러 무시 ${speechErrorToName(error)} mode=IDLE (session=$activeSessionId)")
                return
            }

            logDebug("STT 에러 ${speechErrorToName(error)} mode=$mode (session=$activeSessionId)")

            when (mode) {
                RecognizerMode.PASSIVE_WAKE -> {
                    currentMode = RecognizerMode.IDLE
                    isSpeechDetected = false
                    updateBadgeAppearance()
                    val isSimpleNoMatch = (error == SpeechRecognizer.ERROR_NO_MATCH ||
                            error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)

                    val delayMs = if (isSimpleNoMatch) {
                        consecutiveErrorCount = 0
                        PASSIVE_RETRY_DELAY_MS
                    } else {
                        consecutiveErrorCount = (consecutiveErrorCount + 1).coerceAtMost(4)
                        if (error == SpeechRecognizer.ERROR_CLIENT ||
                            error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                            error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED
                        ) {
                            recreateRecognizer()
                        }
                        350L * consecutiveErrorCount
                    }

                    if (!isListeningActive) {
                        mainHandler.postDelayed({
                            if (isRunning && !isListeningActive) startPassiveWakeListening()
                        }, delayMs)
                    }
                }
                RecognizerMode.ACTIVE_COMMAND -> {
                    currentMode = RecognizerMode.IDLE
                    isSpeechDetected = false
                    isListeningActive = false
                    if (error == SpeechRecognizer.ERROR_CLIENT ||
                        error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                        error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED
                    ) {
                        recreateRecognizer()
                    }
                    waveformView.reset()
                    expandedPanel.visibility = View.GONE
                    badgeContainer.visibility = View.VISIBLE
                    ModuGoStateManager.currentState = AgentState.IDLE_WAKE_LISTENING
                    updateBadgeAppearance()
                    mainHandler.postDelayed({
                        if (isRunning) startPassiveWakeListening()
                    }, 300L)
                }
                RecognizerMode.VOICE_FEEDBACK -> {
                    currentMode = RecognizerMode.IDLE
                    isSpeechDetected = false
                    FeedbackStore.recordNegative(
                        context = this@VoiceWakeOverlayService,
                        operator = lastRouteOperator,
                        promptText = lastRefinedText,
                        voiceComment = ""
                    )
                    finishFeedbackSession("아쉬워요 의견을 저장했습니다. (앱에서 일괄 전송 가능)")
                }
                RecognizerMode.IDLE -> Unit
            }
        }

        override fun onResults(results: Bundle?) {
            if (!isRunning) return
            val mode = currentMode
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)

            when (mode) {
                RecognizerMode.PASSIVE_WAKE -> {
                    currentMode = RecognizerMode.IDLE
                    isSpeechDetected = false
                    val heard = matches?.joinToString(" ") ?: ""
                    val matched = isWakeWord(heard)
                    logDebug("호출어 최종 인식: \"$heard\" (후보=${matches?.size ?: 0}) -> wakeWordMatch=$matched")
                    if (matched) {
                        startActiveCommandListening()
                    } else if (!isListeningActive) {
                        updateBadgeAppearance()
                        mainHandler.postDelayed({
                            if (isRunning && !isListeningActive) startPassiveWakeListening()
                        }, PASSIVE_RETRY_DELAY_MS)
                    }
                }
                RecognizerMode.ACTIVE_COMMAND -> {
                    currentMode = RecognizerMode.IDLE
                    val spoken = matches?.firstOrNull()?.trim().orEmpty()
                    logDebug("액티브 최종 인식: \"$spoken\" (후보=${matches?.size ?: 0})")
                    if (spoken.isNotEmpty()) {
                        val matchedChip = if (spoken.length <= 6) matchQuickChip(spoken) else null
                        if (matchedChip != null) {
                            triggerQuickChip(matchedChip)
                        } else {
                            handleFinalCommand(spoken)
                        }
                    } else {
                        onError(SpeechRecognizer.ERROR_NO_MATCH)
                    }
                }
                RecognizerMode.VOICE_FEEDBACK -> {
                    currentMode = RecognizerMode.IDLE
                    val comment = matches?.firstOrNull()?.trim().orEmpty()
                    logDebug("피드백 최종 인식: \"$comment\"")
                    FeedbackStore.recordNegative(
                        context = this@VoiceWakeOverlayService,
                        operator = lastRouteOperator,
                        promptText = lastRefinedText,
                        voiceComment = comment
                    )
                    finishFeedbackSession("의견을 저장했습니다. 앱의 '피드백 보내기'에서 전송할 수 있습니다.")
                }
                RecognizerMode.IDLE -> Unit
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (!isRunning) return
            val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            when (currentMode) {
                RecognizerMode.PASSIVE_WAKE -> {
                    val partial = matches?.joinToString(" ") ?: ""
                    val matched = isWakeWord(partial)
                    logDebug("호출어 부분 인식: \"$partial\" -> wakeWordMatch=$matched")
                    if (!isListeningActive && matched) {
                        currentMode = RecognizerMode.IDLE
                        isSpeechDetected = false
                        startActiveCommandListening()
                    }
                }
                RecognizerMode.ACTIVE_COMMAND -> {
                    val partial = matches?.firstOrNull()
                    if (!partial.isNullOrBlank()) {
                        logDebug("액티브 부분 인식: \"$partial\"")
                        statusTextView.text = partial
                        val matchedChip = if (partial.trim().length <= 5) matchQuickChip(partial) else null
                        if (matchedChip != null) {
                            triggerQuickChip(matchedChip)
                        }
                    }
                }
                RecognizerMode.VOICE_FEEDBACK -> {
                    val partial = matches?.firstOrNull()
                    if (!partial.isNullOrBlank()) statusTextView.text = partial
                }
                RecognizerMode.IDLE -> Unit
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    // =========================================================================
    // 1단계: SpeechRecognizer 단독 상시 대기 (Warm-up 재사용 + 200ms 재시작)
    // =========================================================================
    private fun startPassiveWakeListening() {
        if (!isRunning || isListeningActive) return
        ensureRecognizerReady()

        activeSessionId++
        isSpeechDetected = false
        currentMode = RecognizerMode.PASSIVE_WAKE
        updateBadgeAppearance()
        logDebug("패시브 호출어 대기 startListening() (session=$activeSessionId)")

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            // 기기에 한국어 오프라인 음성 데이터가 설치되어 있으면 인터넷 전송 없이 우선 처리
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
        try {
            speechRecognizer?.startListening(intent)
        } catch (e: Exception) {
            logDebug("패시브 startListening 실패: ${e.javaClass.simpleName}")
            currentMode = RecognizerMode.IDLE
            isSpeechDetected = false
            recreateRecognizer()
            updateBadgeAppearance()
            mainHandler.postDelayed({
                if (isRunning && !isListeningActive) startPassiveWakeListening()
            }, 400L)
        }
    }

    // =========================================================================
    // 2단계: 준비된 SpeechRecognizer로 즉시 액티브 명령어 인식
    // =========================================================================
    private fun startActiveCommandListening() {
        if (!isRunning) return
        val mySession = ++activeSessionId
        logDebug("startActiveCommandListening() 진입 (session=$mySession) -> expandedPanel VISIBLE 요청")
        currentMode = RecognizerMode.IDLE
        isSpeechDetected = false
        cancelRecognizer()
        ensureRecognizerReady()

        isListeningActive = true
        isFeedbackListening = false
        isQuickCommandTriggered = false
        ModuGoStateManager.currentState = AgentState.ACTIVE_STT_LISTENING
        updateBadgeAppearance()

        badgeContainer.visibility = View.GONE
        expandedPanel.visibility = View.VISIBLE
        waveformView.visibility = View.VISIBLE
        quickGridContainer.visibility = View.VISIBLE
        resetQuickChipStyles()
        waveformView.reset()
        engineBadgeText.text = "🎙️ 듣는 중..."
        statusTextView.text = "네, 말씀하세요! (아래 버튼도 가능)"

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }

        speak("네, 말씀하세요.") {
            if (!isRunning || mySession != activeSessionId) {
                logDebug("액티브 TTS 완료 콜백 무시 (isRunning=$isRunning, mySession=$mySession, active=$activeSessionId)")
                return@speak
            }
            ensureRecognizerReady()
            currentMode = RecognizerMode.ACTIVE_COMMAND
            logDebug("액티브 startListening() 호출 (session=$mySession)")
            try {
                speechRecognizer?.startListening(intent)
            } catch (e: Exception) {
                logDebug("액티브 startListening 실패: ${e.javaClass.simpleName}")
                currentMode = RecognizerMode.IDLE
                isListeningActive = false
                recreateRecognizer()
                waveformView.reset()
                expandedPanel.visibility = View.GONE
                badgeContainer.visibility = View.VISIBLE
                ModuGoStateManager.currentState = AgentState.IDLE_WAKE_LISTENING
                updateBadgeAppearance()
                mainHandler.postDelayed({
                    if (isRunning) startPassiveWakeListening()
                }, 400L)
            }
        }
    }

    /** 부정(👎) 버튼 클릭 시 불편 사항을 음성으로 수집해 [FeedbackStore]에 저장합니다. */
    private fun startVoiceFeedbackListening() {
        if (!isRunning) return
        val mySession = ++activeSessionId
        currentMode = RecognizerMode.IDLE
        isSpeechDetected = false
        cancelRecognizer()
        ensureRecognizerReady()

        isListeningActive = true
        isFeedbackListening = true
        ModuGoStateManager.currentState = AgentState.ACTIVE_STT_LISTENING
        updateBadgeAppearance()

        badgeContainer.visibility = View.GONE
        expandedPanel.visibility = View.VISIBLE
        waveformView.visibility = View.VISIBLE
        quickGridContainer.visibility = View.GONE
        waveformView.reset()
        engineBadgeText.text = "💬 불편한 점 말씀하기"
        statusTextView.text = "어떤 점이 불편하셨나요?"

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }

        speak("어떤 점이 불편하셨나요? 짧게 말씀해 주세요.") {
            if (!isRunning || mySession != activeSessionId) return@speak
            ensureRecognizerReady()
            currentMode = RecognizerMode.VOICE_FEEDBACK
            try {
                speechRecognizer?.startListening(intent)
            } catch (_: Exception) {
                currentMode = RecognizerMode.IDLE
                finishFeedbackSession("의견 저장을 마쳤습니다.")
            }
        }
    }

    private fun finishFeedbackSession(message: String) {
        if (!isRunning) return
        currentMode = RecognizerMode.IDLE
        isSpeechDetected = false
        isListeningActive = false
        isFeedbackListening = false
        waveformView.reset()
        expandedPanel.visibility = View.GONE
        badgeContainer.visibility = View.VISIBLE
        ModuGoStateManager.resetToIdle()
        updateBadgeAppearance()
        Toast.makeText(this@VoiceWakeOverlayService, message, Toast.LENGTH_SHORT).show()
        mainHandler.postDelayed({
            if (isRunning) startPassiveWakeListening()
        }, 1200L)
    }

    /**
     * 최종 STT 발화를 [NanoRefineActivity]로 보내 정제한 뒤,
     * TTS 안내 → [IntentRouter.executeRoute] 실행 → (접근성 ON 시) 자동 입력/전송까지 연결합니다.
     */
    private fun handleFinalCommand(rawSpeech: String) {
        if (!isRunning) return
        waveformView.reset()
        waveformView.visibility = View.GONE
        quickGridContainer.visibility = View.GONE
        statusTextView.text = "말씀을 정리하고 있어요..."
        engineBadgeText.text = "🤖 문장 정리 중..."

        ModuGoStateManager.onNanoRefineCompleted = { speech, refinedText, usedNano ->
            mainHandler.post {
                ModuGoStateManager.onNanoRefineCompleted = null
                if (!isRunning) return@post

                engineBadgeText.text = if (usedNano) {
                    "✨ Gemini Nano (온디바이스 LLM) 적용됨"
                } else {
                    "⚙️ 기본 규칙 정제 적용됨 (Nano 미지원/오류)"
                }

                val routeResult = IntentRouter.refineAndClassify(speech).copy(
                    refinedText = refinedText
                )

                lastRouteOperator = routeResult.operator
                lastRefinedText = routeResult.refinedText
                statusTextView.text = "[${routeResult.operatorName} 연결]\n${routeResult.refinedText}"

                val isTrainRequest = speech.contains(Regex("KTX|ktx|기차|코레일"))
                val isAccEnabled = ModuGoSendAccessibilityService.instance != null
                val guideMessage = when {
                    routeResult.isPhoneCall ->
                        "${routeResult.operatorName}에 전화를 겁니다. 연결되면 ${routeResult.refinedText} 라고 말씀하세요."
                    routeResult.isSms ->
                        "${routeResult.operatorName} 문자 화면을 엽니다. 내용을 확인하고 보내기를 눌러주세요."
                    isTrainRequest && isAccEnabled ->
                        "${routeResult.operatorName}를 열고 기차 예매 메뉴로 이동해 ${routeResult.refinedText} 라고 전송해 드릴게요."
                    isAccEnabled ->
                        "${routeResult.operatorName}를 열고 ${routeResult.refinedText} 라고 바로 전송해 드릴게요."
                    else ->
                        "${routeResult.operatorName}가 열리면 아래 글쓰기 칸을 한 번 눌러주세요. ${routeResult.refinedText} 라고 바로 넣어드릴게요."
                }

                speak(guideMessage) {
                    if (!isRunning) return@speak
                    expandedPanel.visibility = View.GONE
                    badgeContainer.visibility = View.VISIBLE
                    isListeningActive = false

                    IntentRouter.executeRoute(this@VoiceWakeOverlayService, routeResult)
                    // 에이닷올 미설치 폴백(KAKAO)까지 반영된 실제 targetOperator 저장
                    lastRouteOperator = ModuGoStateManager.targetOperator.toString()
                    updateBadgeAppearance()

                    // 전화/문자가 아니고 접근성 서비스가 켜져 있다면 1.2초 뒤 자동 입력 + 전송 시도
                    // (꺼져 있으면 입력란 포커스 시 ModuGoImeService / 클립보드 버튼으로 폴백)
                    if (!routeResult.isPhoneCall && !routeResult.isSms && isAccEnabled) {
                        val actualOp = ModuGoStateManager.targetOperator.toString()
                        val targetPkg = IntentRouter.getTargetPackage(actualOp)
                        val roomTitle = if (actualOp == "KAKAO") KAKAO_TOKTOK_ROOM_TITLE else null
                        val menuKeywords = if (actualOp == "SKT" && isTrainRequest) {
                            ADOT_TRAIN_MENU_KEYWORDS
                        } else {
                            null
                        }
                        mainHandler.postDelayed({
                            if (!isRunning) return@postDelayed
                            ModuGoSendAccessibilityService.instance?.injectTextAndSend(
                                targetPkg = targetPkg,
                                text = routeResult.refinedText,
                                autoSend = true,
                                targetChatRoomTitle = roomTitle,
                                targetMenuKeywords = menuKeywords
                            )
                        }, 1200L)
                    }

                    mainHandler.postDelayed({
                        if (isRunning) startPassiveWakeListening()
                    }, 1800L)
                }
            }
        }

        val refineIntent = Intent(this@VoiceWakeOverlayService, NanoRefineActivity::class.java).apply {
            putExtra(NanoRefineActivity.EXTRA_RAW_SPEECH, rawSpeech)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
        startActivity(refineIntent)
    }

    private fun stopListening() {
        activeSessionId++
        currentMode = RecognizerMode.IDLE
        isSpeechDetected = false
        isListeningActive = false
        isFeedbackListening = false
        isQuickCommandTriggered = false
        waveformView.reset()
        expandedPanel.visibility = View.GONE
        badgeContainer.visibility = View.VISIBLE
        ModuGoStateManager.currentState = AgentState.IDLE_WAKE_LISTENING
        updateBadgeAppearance()
        cancelRecognizer()
        mainHandler.postDelayed({
            if (isRunning && !isListeningActive) startPassiveWakeListening()
        }, PASSIVE_RETRY_DELAY_MS)
    }

    private fun speak(message: String, onDone: (() -> Unit)? = null) {
        if (!isRunning) {
            onTtsDoneAction = null
            return
        }
        onTtsDoneAction = onDone
        val currentTts = tts
        if (currentTts == null) {
            onTtsDoneAction?.invoke()
            onTtsDoneAction = null
            return
        }
        val utteranceId = "modugo_${System.currentTimeMillis()}"
        val res = currentTts.speak(message, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        if (res != TextToSpeech.SUCCESS) {
            logDebug("TTS speak 실패 (res=$res) -> 콜백 즉시 실행")
            onTtsDoneAction?.invoke()
            onTtsDoneAction = null
        }
    }

    private fun destroyRecognizer() {
        try {
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        }
        speechRecognizer = null
    }

    /** 서비스의 모든 핸들러·리소스·오버레이를 안전하게 정리하고 종료 콜백을 호출합니다. */
    private fun performFullShutdown() {
        if (!isRunning && currentInstance == null) {
            onShutdownComplete?.invoke()
            onShutdownComplete = null
            return
        }

        isRunning = false
        isSpeechDetected = false
        isListeningActive = false
        isFeedbackListening = false
        isQuickCommandTriggered = false
        currentMode = RecognizerMode.IDLE
        activeSessionId++
        onTtsDoneAction = null
        mainHandler.removeCallbacksAndMessages(null)

        onRunningStateChanged?.invoke(false)

        ModuGoStateManager.onRequestVoiceIntervention = null
        ModuGoStateManager.onImeVisibilityChanged = null
        ModuGoStateManager.onNanoRefineCompleted = null

        destroyRecognizer()
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null

        try {
            windowManager.removeView(badgeContainer)
        } catch (_: Exception) {
        }
        try {
            windowManager.removeView(expandedPanel)
        } catch (_: Exception) {
        }

        currentInstance = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()

        val callback = onShutdownComplete
        onShutdownComplete = null
        callback?.invoke()
    }

    override fun onDestroy() {
        performFullShutdown()
        super.onDestroy()
    }
}

/**
 * 실시간 마이크 음량(rmsdB)을 7개의 둥근 막대 애니메이션으로 시각화하는 커스텀 파형 뷰
 */
class VoiceWaveformView(context: Context) : View(context) {

    private val barCount = 7
    private val barHeights = FloatArray(barCount) { 0.15f }
    private val targetHeights = FloatArray(barCount) { 0.15f }
    private var phase = 0f

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#66BB6A")
        style = Paint.Style.FILL
    }
    private val rect = RectF()

    /** [RecognitionListener.onRmsChanged]에서 받은 데시벨 값을 정규화하여 목표 막대 높이를 갱신합니다. */
    fun updateAmplitude(rmsdB: Float) {
        val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
        phase += 0.65f

        for (i in 0 until barCount) {
            val centerFactor = 1f - (kotlin.math.abs(i - (barCount - 1) / 2f) / (barCount / 2f + 0.5f))
            val wave = ((sin(phase + i * 0.9f) + 1f) * 0.5f) * 0.45f + 0.55f
            targetHeights[i] = (0.14f + normalized * 0.86f * centerFactor * wave).coerceIn(0.14f, 1f)
        }
        postInvalidate()
    }

    /** 모든 막대를 최소 대기 높이(0.15f)로 초기화합니다. */
    fun reset() {
        for (i in 0 until barCount) {
            targetHeights[i] = 0.15f
            barHeights[i] = 0.15f
        }
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val slotWidth = w / barCount
        val barWidth = slotWidth * 0.42f
        val radius = barWidth / 2f
        val centerY = h / 2f
        var needsNextFrame = false

        for (i in 0 until barCount) {
            val diff = targetHeights[i] - barHeights[i]
            if (kotlin.math.abs(diff) > 0.01f) {
                barHeights[i] += diff * 0.35f
                needsNextFrame = true
            } else {
                barHeights[i] = targetHeights[i]
            }

            val barH = (h * barHeights[i]).coerceAtLeast(barWidth)
            val left = i * slotWidth + (slotWidth - barWidth) / 2f
            val top = centerY - barH / 2f
            rect.set(left, top, left + barWidth, top + barH)
            canvas.drawRoundRect(rect, radius, radius, barPaint)
        }

        if (needsNextFrame) {
            postInvalidateOnAnimation()
        }
    }
}
