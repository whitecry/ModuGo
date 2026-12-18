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
 * 2. 확장 패널 (`expandedPanel`): 실시간 음성 파형([VoiceWaveformView]), 엔진 배지, 인식 결과 텍스트 표시
 * 3. 피드백 수집 (`/`): 타깃 앱 위임 상태에서 긍정 카운트 또는 음성 불편 사항 로컬 저장([FeedbackStore])
 */
package kr.ai.ngg.modugo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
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

    private lateinit var windowManager: WindowManager

    // ── 플로팅 배지 오버레이 뷰 ──
    private lateinit var badgeContainer: LinearLayout
    private lateinit var badgeStatusText: TextView
    private lateinit var btnThumbUp: TextView
    private lateinit var btnThumbDown: TextView
    private lateinit var badgeParams: WindowManager.LayoutParams

    // ── 중앙 확장 패널(STT/파형 안내) 오버레이 뷰 ──
    private lateinit var expandedPanel: LinearLayout
    private lateinit var waveformView: VoiceWaveformView
    private lateinit var statusTextView: TextView
    private lateinit var engineBadgeText: TextView

    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null

    /** 현재 액티브 명령 또는 피드백 STT 세션 진행 여부 */
    private var isListeningActive = false

    /** 현재 세션이 음성 피드백 수집 모드인지 여부 */
    private var isFeedbackListening = false

    /** 비동기 STT/TTS 콜백 역전 및 중복 처리를 방지하기 위한 단조 증가 세션 ID */
    private var activeSessionId = 0

    /** 직전 TTS 발화가 끝난 뒤 실행할 후속 액션 (예: TTS 완료 후 마이크 오픈) */
    private var onTtsDoneAction: (() -> Unit)? = null

    // ── 피드백 기록용 직전 라우팅 컨텍스트 ──
    private var lastRouteOperator: String = "KT"
    private var lastRefinedText: String = ""

    companion object {
        private const val TAG = "ModuGoWake"
        private const val CHANNEL_ID = "modugo_voice_channel"
        private const val NOTIFICATION_ID = 1001

        /** Debug 빌드에서만 로그를 출력하기 위한 헬퍼 */
        private fun logDebug(msg: String) {
            if (BuildConfig.DEBUG) {
                Log.d(TAG, msg)
            }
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
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        tts = TextToSpeech(this, this)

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

        // IME 키보드 등에서 음성 재호출 요청 시 액티브 STT 시작
        ModuGoStateManager.onRequestVoiceIntervention = {
            mainHandler.post { startActiveCommandListening() }
        }

        // 키보드 표시/숨김 시 배지 위치(하단↔상단) 자동 이동
        ModuGoStateManager.onImeVisibilityChanged = {
            mainHandler.post { updateBadgeAppearance() }
        }

        // 초기 서비스 안정화 후 패시브 호출어 대기 시작
        mainHandler.postDelayed({ startPassiveWakeListening() }, 800L)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.KOREAN
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}

                override fun onDone(utteranceId: String?) {
                    mainHandler.post {
                        onTtsDoneAction?.invoke()
                        onTtsDoneAction = null
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    mainHandler.post {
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

    /** 큰 글씨 커스텀 RemoteViews 레이아웃(`notification_modugo.xml`)을 적용한 상시 알림 생성 */
    private fun buildNotification(): Notification {
        val customView = android.widget.RemoteViews(packageName, R.layout.notification_modugo)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(customView)
            .setCustomBigContentView(customView)
            .setOngoing(true)
            .build()
    }

    /** 플로팅 배지와 중앙 확장 패널 오버레이 뷰를 생성하고 WindowManager에 부착합니다. */
    private fun setupOverlayViews() {
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        // 1. 플로팅 배지 (평상시: 모두야 가자 / 대화 중: 대화 중 | | )
        badgeContainer = LinearLayout(this).apply {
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
                // 길게 누르면 대기 상태로 강제 리셋
                setOnLongClickListener {
                    ModuGoStateManager.resetToIdle()
                    updateBadgeAppearance()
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
                    Toast.makeText(context, "좋아요! 의견을 반영하겠습니다.", Toast.LENGTH_SHORT).show()
                    ModuGoStateManager.resetToIdle()
                    updateBadgeAppearance()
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

        // 2. STT 변환 및 정제 결과 안내 패널 (모두고 브랜드 아이콘 + 실시간 파형 포함)
        expandedPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(24.dp(), 18.dp(), 24.dp(), 20.dp())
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
                layoutParams = LinearLayout.LayoutParams(
                    180.dp(),
                    44.dp()
                ).apply {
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
            }
            addView(statusTextView)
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

    /** 현재 [AgentState] 및 키보드 가시성([ModuGoStateManager.isImeVisible])에 따라 배지 UI/위치를 갱신합니다. */
    private fun updateBadgeAppearance() {
        val state = ModuGoStateManager.currentState
        val isDelegated = state == AgentState.DELEGATED_TO_TARGET_AI
        val shouldMoveTop = ModuGoStateManager.isImeVisible || isDelegated

        badgeStatusText.text = when (state) {
            AgentState.DELEGATED_TO_TARGET_AI -> "🔵 대화 중"
            AgentState.ACTIVE_STT_LISTENING -> if (isFeedbackListening) "🟠 의견 듣는 중..." else "🔴 듣는 중..."
            else -> "🟢 모두야 가자"
        }

        val showFeedback = isDelegated
        btnThumbUp.visibility = if (showFeedback) View.VISIBLE else View.GONE
        btnThumbDown.visibility = if (showFeedback) View.VISIBLE else View.GONE

        val bgColor = when (state) {
            AgentState.DELEGATED_TO_TARGET_AI -> "#1565C0"
            AgentState.ACTIVE_STT_LISTENING -> if (isFeedbackListening) "#EF6C00" else "#C62828"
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

    /** 한국어 음성 인식 오인식 패턴까지 고려한 호출어(Wake Word) 매칭 */
    private fun isWakeWord(text: String): Boolean {
        return text.contains(Regex("모두야|모두고|모두\\s*가자|어디야\\s*가자|모두\\s*야|가자"))
    }

    /** 백그라운드에서 호출어를 감지하는 패시브 대기 루프를 시작합니다. */
    private fun startPassiveWakeListening() {
        if (isListeningActive) return
        val mySession = ++activeSessionId
        destroyRecognizer()
        logDebug("패시브 대기 시작")

        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    if (mySession != activeSessionId) return
                    logDebug("마이크 준비됨")
                }

                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}

                override fun onError(error: Int) {
                    if (mySession != activeSessionId) return
                    logDebug("패시브 인식 에러 code=$error")
                    if (!isListeningActive) {
                        mainHandler.postDelayed({ startPassiveWakeListening() }, 2000L)
                    }
                }

                override fun onResults(results: Bundle?) {
                    if (mySession != activeSessionId) return
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val heard = matches?.joinToString(" ") ?: ""
                    if (isWakeWord(heard)) {
                        startActiveCommandListening()
                    } else if (!isListeningActive) {
                        mainHandler.postDelayed({ startPassiveWakeListening() }, 800L)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (mySession != activeSessionId) return
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.joinToString(" ") ?: ""
                    if (!isListeningActive && isWakeWord(partial)) {
                        startActiveCommandListening()
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }
        try {
            speechRecognizer?.startListening(intent)
        } catch (e: Exception) {
            logDebug("startListening 실패: ${e.javaClass.simpleName}")
        }
    }

    /**
     * 호출어 감지 또는 배지 클릭 시 실행되는 액티브 음성 명령 인식 세션입니다.
     * TTS 안내("네, 말씀하세요.") 종료 후 마이크를 열고 실시간 파형을 갱신합니다.
     */
    private fun startActiveCommandListening() {
        val mySession = ++activeSessionId
        isListeningActive = true
        isFeedbackListening = false
        ModuGoStateManager.currentState = AgentState.ACTIVE_STT_LISTENING
        updateBadgeAppearance()

        badgeContainer.visibility = View.GONE
        expandedPanel.visibility = View.VISIBLE
        waveformView.visibility = View.VISIBLE
        waveformView.reset()
        engineBadgeText.text = "🎙️ 듣는 중..."
        statusTextView.text = "네, 말씀하세요!"

        destroyRecognizer()

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }

        speak("네, 말씀하세요.") {
            if (mySession != activeSessionId) return@speak

            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        if (mySession != activeSessionId) return
                        logDebug("액티브 마이크 준비됨")
                    }

                    override fun onBeginningOfSpeech() {}

                    override fun onRmsChanged(rmsdB: Float) {
                        if (mySession != activeSessionId) return
                        waveformView.updateAmplitude(rmsdB)
                    }

                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}

                    override fun onError(error: Int) {
                        if (mySession != activeSessionId) return
                        logDebug("액티브 인식 에러 code=$error")
                        isListeningActive = false
                        waveformView.reset()
                        expandedPanel.visibility = View.GONE
                        badgeContainer.visibility = View.VISIBLE
                        ModuGoStateManager.currentState = AgentState.IDLE_WAKE_LISTENING
                        updateBadgeAppearance()
                        mainHandler.postDelayed({ startPassiveWakeListening() }, 2000L)
                    }

                    override fun onResults(results: Bundle?) {
                        if (mySession != activeSessionId) return
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val spoken = matches?.firstOrNull()?.trim().orEmpty()
                        if (spoken.isNotEmpty()) {
                            handleFinalCommand(spoken)
                        } else {
                            onError(SpeechRecognizer.ERROR_NO_MATCH)
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        if (mySession != activeSessionId) return
                        val partial = partialResults
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                        if (!partial.isNullOrBlank()) {
                            statusTextView.text = partial
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }

            try {
                speechRecognizer?.startListening(intent)
            } catch (e: Exception) {
                logDebug("액티브 startListening 실패: ${e.javaClass.simpleName}")
                if (mySession == activeSessionId) {
                    isListeningActive = false
                    waveformView.reset()
                    expandedPanel.visibility = View.GONE
                    badgeContainer.visibility = View.VISIBLE
                }
            }
        }
    }

    /** 부정() 버튼 클릭 시 불편 사항을 음성으로 수집해 [FeedbackStore]에 저장합니다. */
    private fun startVoiceFeedbackListening() {
        val mySession = ++activeSessionId
        isListeningActive = true
        isFeedbackListening = true
        ModuGoStateManager.currentState = AgentState.ACTIVE_STT_LISTENING
        updateBadgeAppearance()

        badgeContainer.visibility = View.GONE
        expandedPanel.visibility = View.VISIBLE
        waveformView.visibility = View.VISIBLE
        waveformView.reset()
        engineBadgeText.text = "💬 불편한 점 말씀하기"
        statusTextView.text = "어떤 점이 불편하셨나요?"

        destroyRecognizer()

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }

        speak("어떤 점이 불편하셨나요? 짧게 말씀해 주세요.") {
            if (mySession != activeSessionId) return@speak

            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {
                        if (mySession == activeSessionId) waveformView.updateAmplitude(rmsdB)
                    }
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}

                    override fun onError(error: Int) {
                        if (mySession != activeSessionId) return
                        FeedbackStore.recordNegative(
                            context = this@VoiceWakeOverlayService,
                            operator = lastRouteOperator,
                            promptText = lastRefinedText,
                            voiceComment = ""
                        )
                        finishFeedbackSession("아쉬워요 의견을 저장했습니다. (앱에서 일괄 전송 가능)")
                    }

                    override fun onResults(results: Bundle?) {
                        if (mySession != activeSessionId) return
                        val comment = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.trim().orEmpty()
                        FeedbackStore.recordNegative(
                            context = this@VoiceWakeOverlayService,
                            operator = lastRouteOperator,
                            promptText = lastRefinedText,
                            voiceComment = comment
                        )
                        finishFeedbackSession("의견을 저장했습니다. 앱의 '피드백 보내기'에서 전송할 수 있습니다.")
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        if (mySession != activeSessionId) return
                        val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                        if (!partial.isNullOrBlank()) statusTextView.text = partial
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }

            try {
                speechRecognizer?.startListening(intent)
            } catch (_: Exception) {
                finishFeedbackSession("의견 저장을 마쳤습니다.")
            }
        }
    }

    private fun finishFeedbackSession(message: String) {
        isListeningActive = false
        isFeedbackListening = false
        waveformView.reset()
        expandedPanel.visibility = View.GONE
        badgeContainer.visibility = View.VISIBLE
        ModuGoStateManager.resetToIdle()
        updateBadgeAppearance()
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        mainHandler.postDelayed({ startPassiveWakeListening() }, 1500L)
    }

    /**
     * 최종 STT 발화를 [NanoRefineActivity]로 보내 정제한 뒤,
     * TTS 안내 → [IntentRouter.executeRoute] 실행 → (접근성 ON 시) 자동 입력/전송까지 연결합니다.
     */
    private fun handleFinalCommand(rawSpeech: String) {
        waveformView.reset()
        waveformView.visibility = View.GONE
        statusTextView.text = "말씀을 정리하고 있어요..."
        engineBadgeText.text = "🤖 문장 정리 중..."

        ModuGoStateManager.onNanoRefineCompleted = { speech, refinedText, usedNano ->
            mainHandler.post {
                ModuGoStateManager.onNanoRefineCompleted = null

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

                val isAccEnabled = ModuGoSendAccessibilityService.instance != null
                val guideMessage = when {
                    routeResult.isPhoneCall ->
                        "${routeResult.operatorName}에 전화를 겁니다. 연결되면 ${routeResult.refinedText} 라고 말씀하세요."
                    routeResult.isSms ->
                        "${routeResult.operatorName} 문자 화면을 엽니다. 내용을 확인하고 보내기를 눌러주세요."
                    isAccEnabled ->
                        "${routeResult.operatorName}를 열고 ${routeResult.refinedText} 라고 바로 전송해 드릴게요."
                    else ->
                        "${routeResult.operatorName}가 열리면 아래 글쓰기 칸을 한 번 눌러주세요. ${routeResult.refinedText} 라고 바로 넣어드릴게요."
                }

                speak(guideMessage) {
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
                        val targetPkg = IntentRouter.getTargetPackage(ModuGoStateManager.targetOperator.toString())
                        mainHandler.postDelayed({
                            ModuGoSendAccessibilityService.instance?.injectTextAndSend(
                                targetPkg = targetPkg,
                                text = routeResult.refinedText,
                                autoSend = true
                            )
                        }, 1200L)
                    }

                    mainHandler.postDelayed({ startPassiveWakeListening() }, 2000L)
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
        isListeningActive = false
        isFeedbackListening = false
        waveformView.reset()
        expandedPanel.visibility = View.GONE
        badgeContainer.visibility = View.VISIBLE
        ModuGoStateManager.currentState = AgentState.IDLE_WAKE_LISTENING
        updateBadgeAppearance()
        destroyRecognizer()
    }

    private fun speak(message: String, onDone: (() -> Unit)? = null) {
        onTtsDoneAction = onDone
        val utteranceId = "modugo_${System.currentTimeMillis()}"
        val res = tts?.speak(message, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        if (res != TextToSpeech.SUCCESS) {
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

    override fun onDestroy() {
        activeSessionId++
        ModuGoStateManager.onRequestVoiceIntervention = null
        ModuGoStateManager.onImeVisibilityChanged = null
        ModuGoStateManager.onNanoRefineCompleted = null
        destroyRecognizer()
        tts?.stop()
        tts?.shutdown()
        try {
            windowManager.removeView(badgeContainer)
            windowManager.removeView(expandedPanel)
        } catch (_: Exception) {
        }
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