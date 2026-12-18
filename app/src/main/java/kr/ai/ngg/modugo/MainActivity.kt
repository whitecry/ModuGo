/**
 * 모두고 (ModuGo) - Initial Setup Helper & Quick-Launch Dashboard Activity
 *
 * 앱 실행 진입점으로, 고령층 및 시각장애인 사용자가 백그라운드 음성 도우미를
 * 정상적으로 사용할 수 있도록 필수 5단계(+ 선택 1단계) 권한/설정을 단계별로 안내합니다.
 *
 * [2단계 화면 구성]
 * - 1단계 (초기 설정 중, allReady == false): 필수 권한 및 키보드 설정, AI 앱/웹 바로가기, 온디바이스 AI(선택)
 * - 2단계 (필수 설정 완료, allReady == true): 필수 설정 자동 접힘 + 자주 쓰는 큰 버튼 바로가기(2x4, 병원 예약 포함) + 피드백 보내기 + 완전 종료 영역(스크롤 하단 분리)
 */
package kr.ai.ngg.modugo

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.Html
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.mlkit.genai.common.FeatureStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : Activity() {

    // ── 상단 타이틀 ──
    private lateinit var titleText: TextView

    // ── 단계별 설정 버튼 ──
    private lateinit var btnStep1: Button // 필수: 마이크 및 전화 권한
    private lateinit var btnStep2: Button // 필수: 다른 앱 위에 표시(오버레이)
    private lateinit var btnStep3: Button // 필수: 배터리 최적화 제외
    private lateinit var btnStep4: Button // 필수: '모두고 쉬운 키보드' 활성화
    private lateinit var btnStep5: Button // 선택: 자동 전송 도우미(접근성 서비스)
    private lateinit var btnStep6: Button // 필수: 기본 키보드로 '모두고' 선택

    // ── 설정 섹션 접기/펼치기 UI 상태 ──
    private lateinit var stepsContainer: LinearLayout
    private lateinit var btnToggleSteps: Button
    private var isStepsExpanded = true
    private var hasAutoCollapsedOnce = false

    // ── 2단계 전용 컨테이너 (필수 설정 완료 후 노출) ──
    private lateinit var quickMenusContainer: LinearLayout
    private lateinit var feedbackContainer: LinearLayout
    private lateinit var exitContainer: LinearLayout

    // ── 3사 연동 앱/웹 바로가기 버튼 (가로 1줄 배치) ──
    private lateinit var btnAppSkt: Button
    private lateinit var btnAppKt: Button
    private lateinit var btnAppKakao: Button

    // ── 온디바이스 AI (Gemini Nano) 상태 및 다운로드 UI ──
    private lateinit var nanoStatusText: TextView
    private lateinit var btnDownloadNano: Button

    // ── 피드백 일괄 전송 및 시작/종료 버튼 ──
    private lateinit var btnSendFeedback: Button
    private lateinit var btnStart: Button
    private lateinit var btnExit: Button
    private lateinit var summaryText: TextView

    private val handler = Handler(Looper.getMainLooper())

    companion object {
        private const val PKG_SKT = "com.skt.nugu.apollo"
        private const val URL_KT_EEUMCUBE = "https://ax.kt.com/eeumcube"
        private const val PKG_KAKAO = "com.kakao.talk"

        // 이전 기본 키보드 저장용 SharedPreferences 키
        const val PREFS_NAME = "modugo_prefs"
        const val KEY_PREVIOUS_IME_ID = "previous_ime_id"

        // GitHub 저장소 정보 (포크/공개 배포 시 실제 소유자 및 저장소명으로 교체)
        private const val GITHUB_OWNER = "YOUR_GITHUB_ID"
        private const val GITHUB_REPO = "modugo"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 최상위 루트: 상단 스크롤 영역 + 하단 고정 시작 버튼(Sticky Footer)
        val rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }

        val scrollView = ScrollView(this).apply {
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(46, 40, 46, 24)
            setBackgroundColor(Color.WHITE)

            // 타이틀 (1단계: 초기 설정 도우미 / 2단계: 빠른 실행 메뉴)
            titleText = TextView(context).apply {
                text = "모두고 (ModuGo)\n초기 설정 도우미"
                textSize = 26f
                setTextColor(Color.BLACK)
                gravity = Gravity.CENTER
                setPadding(0, 8, 0, 12)
            }
            addView(titleText)

            // 설정 진행률 요약 안내 텍스트
            summaryText = TextView(context).apply {
                text = "설정 상태를 확인하는 중..."
                textSize = 17f
                setTextColor(Color.parseColor("#1565C0"))
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, 20)
            }
            addView(summaryText)

            // ── 섹션 1: 필수 권한 및 키보드 설정 (5단계는 선택) ──
            addView(createSectionHeader("① 필수 권한 및 키보드 설정 (5단계는 선택)"))

            btnToggleSteps = Button(context).apply {
                text = "✅ 필수 5단계 완료 (누르면 다시 보기 ▼)"
                textSize = 16f
                setTextColor(Color.parseColor("#1B5E20"))
                setPadding(30, 24, 30, 24)
                visibility = View.GONE
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 20f
                    setColor(Color.parseColor("#E8F5E9"))
                    setStroke(4, Color.parseColor("#2E7D32"))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 16 }
                setOnClickListener {
                    isStepsExpanded = !isStepsExpanded
                    updateStepsVisibility()
                }
            }
            addView(btnToggleSteps)

            stepsContainer = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }

            // 1단계: 마이크(STT) + 전화 발신 권한
            btnStep1 = createStepButton {
                requestPermissions(
                    arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CALL_PHONE),
                    100
                )
            }
            stepsContainer.addView(btnStep1)

            // 2단계: 다른 앱 위에 표시(플로팅 배지 및 파형 패널)
            btnStep2 = createStepButton {
                if (!Settings.canDrawOverlays(context)) {
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:$packageName")
                        )
                    )
                } else {
                    Toast.makeText(context, "이미 허용되어 있습니다.", Toast.LENGTH_SHORT).show()
                }
            }
            stepsContainer.addView(btnStep2)

            // 3단계: 배터리 최적화 제외(백그라운드 음성 대기 유지)
            btnStep3 = createStepButton {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                    startActivity(
                        Intent(
                            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:$packageName")
                        )
                    )
                } else {
                    Toast.makeText(context, "이미 해제되어 있습니다.", Toast.LENGTH_SHORT).show()
                }
            }
            stepsContainer.addView(btnStep3)

            // 4단계: 시스템 키보드 목록에서 '모두고 쉬운 키보드' 활성화
            btnStep4 = createStepButton {
                startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            }
            stepsContainer.addView(btnStep4)

            // 5단계(선택): 자동 전송 도우미(접근성 서비스) - 사전 고지 다이얼로그 후 이동
            btnStep5 = createStepButton {
                if (!isAccessibilityEnabled()) {
                    showAccessibilityDisclosureAndOpenSettings()
                } else {
                    Toast.makeText(context, "이미 자동 전송 도우미가 켜져 있습니다.", Toast.LENGTH_SHORT).show()
                }
            }
            stepsContainer.addView(btnStep5)

            // 6단계(필수): 기본 키보드로 '모두고' 선택 (현재 키보드를 먼저 저장한 뒤 피커 호출)
            btnStep6 = createStepButton {
                saveCurrentImeAsPrevious()
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showInputMethodPicker()
                handler.postDelayed({ refreshAllStepStatuses() }, 1500L)
                handler.postDelayed({ refreshAllStepStatuses() }, 3500L)
            }
            stepsContainer.addView(btnStep6)

            addView(stepsContainer)

            // ── 섹션 2 (2단계 전용): 자주 쓰는 큰 버튼 바로가기 (2열 x 4행, 병원 예약 및 피드백 포함) ──
            quickMenusContainer = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            quickMenusContainer.addView(createSectionHeader("⚡ 자주 쓰는 큰 버튼 바로가기"))

            val quickMenus = listOf(
                "📞 전화 대신 걸기" to "전화 대신 걸어줘",
                "🚄 KTX 예매·결제" to "KTX 예매해줘",
                "🍽️ 식당 예약" to "식당 예약해줘",
                "📄 증명서 발급" to "주민등록등본 발급해줘",
                "🏠 부동산 검색" to "부동산 매물 찾아줘",
                "👕 쇼핑 검색" to "의류 쇼핑 검색해줘",
                "🏥 병원 예약" to "병원 예약해줘",
                "💬 피드백 보내기" to "__FEEDBACK__"
            )

            quickMenus.chunked(2).forEach { pair ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = 12 }
                }
                pair.forEachIndexed { idx, (label, samplePrompt) ->
                    val isFeedbackItem = samplePrompt == "__FEEDBACK__"
                    val btn = Button(context).apply {
                        text = label
                        textSize = 16f
                        setTextColor(
                            if (isFeedbackItem) Color.parseColor("#37474F")
                            else Color.parseColor("#0D47A1")
                        )
                        setPadding(12, 26, 12, 26)
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = 20f
                            if (isFeedbackItem) {
                                setColor(Color.parseColor("#ECEFF1"))
                                setStroke(3, Color.parseColor("#607D8B"))
                            } else {
                                setColor(Color.parseColor("#E3F2FD"))
                                setStroke(3, Color.parseColor("#1976D2"))
                            }
                        }
                        layoutParams = LinearLayout.LayoutParams(
                            0,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            1f
                        ).apply {
                            if (idx == 0) marginEnd = 12
                        }
                        setOnClickListener {
                            if (isFeedbackItem) {
                                showFeedbackBatchDialog()
                            } else {
                                val route = IntentRouter.refineAndClassify(samplePrompt)
                                IntentRouter.executeRoute(this@MainActivity, route)
                            }
                        }
                    }
                    row.addView(btn)
                }
                quickMenusContainer.addView(row)
            }
            addView(quickMenusContainer)

            // ── 섹션 3: 3사 연동 앱/웹 확인 (가로 1줄 압축) ──
            addView(createSectionHeader("② AI 서비스 앱 / 웹 바로가기"))

            val appsRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 16 }
            }

            btnAppSkt = createCompactAppButton {
                handleAppCheckOrInstall(PKG_SKT, "SKT 에이닷")
            }
            btnAppKt = createCompactAppButton {
                openWebUrl(URL_KT_EEUMCUBE)
            }
            btnAppKakao = createCompactAppButton(marginEnd = 0) {
                handleAppCheckOrInstall(PKG_KAKAO, "카카오톡")
            }

            appsRow.addView(btnAppSkt)
            appsRow.addView(btnAppKt)
            appsRow.addView(btnAppKakao)
            addView(appsRow)

            // ── 섹션 4: 온디바이스 AI 문장 정리 (Gemini Nano) ──
            addView(createSectionHeader("③ 온디바이스 AI 문장 정리 (선택)"))

            nanoStatusText = TextView(context).apply {
                text = "AI 모델 상태 확인 중..."
                textSize = 15f
                setTextColor(Color.parseColor("#424242"))
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, 12)
            }
            addView(nanoStatusText)

            btnDownloadNano = createStepButton {
                btnDownloadNano.isEnabled = false
                btnDownloadNano.text = "⏳ Gemini Nano 확인 및 다운로드 중..."
                CoroutineScope(Dispatchers.Main).launch {
                    GeminiNanoRefiner.downloadIfNeeded(
                        onProgress = { msg ->
                            runOnUiThread { nanoStatusText.text = msg }
                        },
                        onComplete = { success ->
                            runOnUiThread {
                                btnDownloadNano.isEnabled = !success
                                btnDownloadNano.text = if (success) {
                                    "✅ Gemini Nano 준비 완료"
                                } else {
                                    "⚙️ 기본 규칙 정제 사용 (재시도)"
                                }
                            }
                        }
                    )
                }
            }
            btnDownloadNano.text = "✨ Gemini Nano 상태 확인 / 다운로드"
            addView(btnDownloadNano)

            // ── 섹션 5 (2단계 전용): 쌓인 피드백 일괄 전송 ──
            feedbackContainer = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            feedbackContainer.addView(createSectionHeader("💬 피드백 보내기"))

            btnSendFeedback = Button(context).apply {
                textSize = 16f
                setTextColor(Color.WHITE)
                setPadding(16, 22, 16, 22)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 18f
                    setColor(Color.parseColor("#455A64"))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 20 }
                setOnClickListener {
                    showFeedbackBatchDialog()
                }
            }
            feedbackContainer.addView(btnSendFeedback)
            addView(feedbackContainer)

            // ── 섹션 6 (2단계 전용): 서비스 제어 / 완전 종료 (하단 시작 버튼과 시각적 분리) ──
            exitContainer = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = 4
                    bottomMargin = 16
                }
            }
            exitContainer.addView(createSectionHeader("⚙️ 실행 중인 음성 도우미 제어"))

            btnExit = Button(context).apply {
                text = "음성 도우미(배지)가 실행 중이 아닙니다"
                textSize = 15f
                isEnabled = false
                setPadding(18, 22, 18, 22)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                setOnClickListener {
                    confirmAndExitCompletely()
                }
            }
            exitContainer.addView(btnExit)
            addView(exitContainer)
        }

        scrollView.addView(layout)
        rootLayout.addView(scrollView)

        // ── 하단 고정 영역 (Sticky Footer): 음성 도우미 시작 버튼 단독 배치 (오터치 방지) ──
        val footerLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(46, 18, 46, 32)
            setBackgroundColor(Color.WHITE)
            elevation = 14f

            btnStart = Button(context).apply {
                text = "🔒 모두고 음성 도우미 시작하기 (0/5)"
                textSize = 20f
                setTextColor(Color.WHITE)
                isEnabled = false
                setPadding(24, 34, 24, 34)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                setOnClickListener {
                    startVoiceServiceIfReady()
                }
            }
            addView(btnStart)
        }
        rootLayout.addView(footerLayout)

        // Edge-to-Edge 시스템 바 안전 여백 적용 (Android 11+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            rootLayout.setOnApplyWindowInsetsListener { view, insets ->
                val systemBars = insets.getInsets(WindowInsets.Type.systemBars())
                view.setPadding(
                    systemBars.left,
                    systemBars.top,
                    systemBars.right,
                    systemBars.bottom
                )
                insets
            }
        }

        setContentView(rootLayout)
    }

    override fun onResume() {
        super.onResume()
        VoiceWakeOverlayService.onRunningStateChanged = {
            runOnUiThread { updateExitButtonState() }
        }
        refreshAllStepStatuses()
        refreshFeedbackButton()
        checkNanoStatusUI()
        updateExitButtonState()
    }

    override fun onPause() {
        VoiceWakeOverlayService.onRunningStateChanged = null
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            refreshAllStepStatuses()
            refreshFeedbackButton()
            updateExitButtonState()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshAllStepStatuses()
    }

    /** 현재 기본 키보드가 모두고가 아니면 이전 키보드 ID로 저장합니다. */
    private fun saveCurrentImeAsPrevious() {
        val currentDefaultIme = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.DEFAULT_INPUT_METHOD
        ) ?: return

        if (!currentDefaultIme.startsWith("$packageName/")) {
            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_PREVIOUS_IME_ID, currentDefaultIme)
                .apply()
        }
    }

    /** 완전 종료 시 저장해 둔 이전 키보드로 복구를 시도합니다. */
    private fun restorePreviousImeOrShowPicker() {
        val restored = ModuGoImeService.instance?.restorePreviousInputMethod(this) ?: false
        if (!restored && isStep6ImeSelectedAsDefault()) {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showInputMethodPicker()
            Toast.makeText(this, "원래 사용하시던 키보드를 선택해 주세요.", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * [VoiceWakeOverlayService]가 실제로 살아 있을 때만 완전 종료 버튼을 활성화합니다.
     * 시작 버튼과 혼동되지 않도록 연한 아웃라인 스타일과 명확한 상태 문구를 사용합니다.
     */
    private fun updateExitButtonState() {
        val isServiceRunning = VoiceWakeOverlayService.isRunning
        btnExit.isEnabled = isServiceRunning
        if (isServiceRunning) {
            btnExit.text = "⏹️ 배지(음성 도우미) 중지 및 완전 종료"
            btnExit.setTextColor(Color.parseColor("#B71C1C"))
            btnExit.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 18f
                setColor(Color.parseColor("#FFFFFF"))
                setStroke(3, Color.parseColor("#D32F2F"))
            }
        } else {
            btnExit.text = "음성 도우미(배지)가 실행 중이 아닙니다"
            btnExit.setTextColor(Color.parseColor("#9E9E9E"))
            btnExit.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 18f
                setColor(Color.parseColor("#F5F5F5"))
                setStroke(2, Color.parseColor("#E0E0E0"))
            }
        }
    }

    /** 로컬 [FeedbackStore]에 누적된 긍정/부정 건수를 버튼 라벨 및 노출 상태에 반영합니다. */
    private fun refreshFeedbackButton() {
        val pos = FeedbackStore.getPositiveCount(this)
        val neg = FeedbackStore.getNegativeCount(this)
        btnSendFeedback.text = "📤 쌓인 피드백 보내기 (👍 $pos / 👎 $neg)"

        val allReady = isStep1PermissionsGranted() &&
                Settings.canDrawOverlays(this) &&
                isStep3BatteryOptimizationIgnored() &&
                isStep4ImeEnabled() &&
                isStep6ImeSelectedAsDefault()
        feedbackContainer.visibility = if (allReady || pos > 0 || neg > 0) View.VISIBLE else View.GONE
    }

    /**
     * 누적된 피드백 리포트를 미리보기로 보여주고 사용자 승인 후 일괄 전송을 수행합니다.
     * 기본값은 서버가 필요 없는 GitHub Issue 프리필([방식 B])입니다.
     */
    private fun showFeedbackBatchDialog() {
        val currentPos = FeedbackStore.getPositiveCount(this)
        val currentNeg = FeedbackStore.getNegativeCount(this)
        if (currentPos == 0 && currentNeg == 0) {
            Toast.makeText(this, "아직 쌓인 피드백이 없습니다.", Toast.LENGTH_SHORT).show()
            return
        }

        val preview = FeedbackStore.buildBatchReport(this)
        AlertDialog.Builder(this)
            .setTitle("피드백 일괄 전송")
            .setMessage("아래 내용을 GitHub 이슈로 보낼까요?\n\n$preview")
            .setPositiveButton("보내기") { _, _ ->
                FeedbackStore.openBatchGitHubIssue(this, GITHUB_OWNER, GITHUB_REPO)
            }
            .setNegativeButton("취소", null)
            .show()
    }

    /** Gemini Nano 지원/다운로드 상태를 비동기 조회하여 섹션 4 UI를 갱신합니다. */
    private fun checkNanoStatusUI() {
        CoroutineScope(Dispatchers.Main).launch {
            val status = GeminiNanoRefiner.checkDetailedStatus()
            when (status) {
                FeatureStatus.AVAILABLE -> {
                    nanoStatusText.text = "✨ Gemini Nano 사용 가능 (온디바이스 AI)"
                    btnDownloadNano.text = "✅ Gemini Nano 준비 완료"
                    btnDownloadNano.isEnabled = false
                }
                FeatureStatus.DOWNLOADABLE -> {
                    nanoStatusText.text = "📥 Gemini Nano 다운로드 가능 (Wi-Fi 권장)"
                    btnDownloadNano.text = "📥 Gemini Nano 내려받기"
                    btnDownloadNano.isEnabled = true
                }
                FeatureStatus.DOWNLOADING -> {
                    nanoStatusText.text = "⏳ Gemini Nano 다운로드 중..."
                    btnDownloadNano.text = "⏳ 다운로드 진행 중..."
                    btnDownloadNano.isEnabled = false
                }
                else -> {
                    nanoStatusText.text = "⚙️ 기본 규칙 정제 사용 (status=$status)"
                    btnDownloadNano.text = "🔄 Gemini Nano 상태 다시 확인"
                    btnDownloadNano.isEnabled = true
                }
            }
        }
    }

    /** 모든 설정 단계와 연동 앱 설치 상태를 재검사하여 UI 및 시작/종료 버튼 활성화를 갱신합니다. */
    private fun refreshAllStepStatuses() {
        val step1Done = isStep1PermissionsGranted()
        val step2Done = Settings.canDrawOverlays(this)
        val step3Done = isStep3BatteryOptimizationIgnored()
        val step4Done = isStep4ImeEnabled()
        val step5Done = isAccessibilityEnabled()        // 선택
        val step6Done = isStep6ImeSelectedAsDefault()   // 필수

        updateButtonAppearance(btnStep1, "1단계: 마이크 및 전화 권한 허용", step1Done)
        updateButtonAppearance(btnStep2, "2단계: 화면 위 표시(오버레이) 허용", step2Done)
        updateButtonAppearance(btnStep3, "3단계: 백그라운드 배터리 제한 해제", step3Done)
        updateButtonAppearance(btnStep4, "4단계: '모두고 쉬운 키보드' 켜기", step4Done)
        updateOptionalButtonAppearance(btnStep5, "5단계: 자동 전송 도우미(접근성) 켜기", step5Done)
        updateButtonAppearance(btnStep6, "6단계: 기본 키보드로 '모두고' 선택", step6Done)

        val sktInstalled = isPackageInstalled(PKG_SKT)
        val kakaoInstalled = isPackageInstalled(PKG_KAKAO)

        updateCompactAppButton(btnAppSkt, "SKT\n에이닷", sktInstalled)
        updateCompactAppButton(btnAppKakao, "카카오\n톡", kakaoInstalled)

        btnAppKt.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 20f
            setColor(Color.parseColor("#E3F2FD"))
            setStroke(4, Color.parseColor("#1565C0"))
        }
        btnAppKt.text = "🌐 KT\n이음큐브\n(열기)"
        btnAppKt.setTextColor(Color.parseColor("#0D47A1"))

        val completedCount = listOf(step1Done, step2Done, step3Done, step4Done, step6Done).count { it }
        val allReady = completedCount == 5

        // 필수 설정 완료 여부에 따라 타이틀 및 퀵 버튼/피드백/완전 종료 영역 노출 전환 (2단계)
        titleText.text = if (allReady) {
            "모두고 (ModuGo)\n빠른 실행 메뉴"
        } else {
            "모두고 (ModuGo)\n초기 설정 도우미"
        }
        quickMenusContainer.visibility = if (allReady) View.VISIBLE else View.GONE
        exitContainer.visibility = if (allReady) View.VISIBLE else View.GONE

        val hasFeedback = FeedbackStore.getPositiveCount(this) > 0 || FeedbackStore.getNegativeCount(this) > 0
        feedbackContainer.visibility = if (allReady || hasFeedback) View.VISIBLE else View.GONE

        // 필수 5단계 완료 시 최초 1회 자동 접기 처리
        if (allReady) {
            btnToggleSteps.visibility = View.VISIBLE
            if (!hasAutoCollapsedOnce) {
                isStepsExpanded = false
                hasAutoCollapsedOnce = true
            }
        } else {
            btnToggleSteps.visibility = View.GONE
            isStepsExpanded = true
            hasAutoCollapsedOnce = false
        }
        updateStepsVisibility()
        updateExitButtonState()

        summaryText.text = if (allReady) {
            if (step5Done) {
                "🎉 모든 설정이 끝났습니다! 아래 시작 버튼을 누르세요."
            } else {
                "🎉 필수 5단계 완료! (5단계는 선택) 바로 시작할 수 있습니다."
            }
        } else {
            "필수 5단계 중 ${completedCount}단계 완료 (회색 버튼을 눌러 설정하세요)"
        }

        btnStart.isEnabled = allReady
        btnStart.text = if (allReady) {
            "▶ 모두고 음성 도우미 시작하기"
        } else {
            "🔒 모두고 음성 도우미 시작하기 (${completedCount}/5)"
        }

        btnStart.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 24f
            setColor(
                if (allReady) Color.parseColor("#1B5E20")
                else Color.parseColor("#9E9E9E")
            )
        }
    }

    private fun updateStepsVisibility() {
        stepsContainer.visibility = if (isStepsExpanded) View.VISIBLE else View.GONE
        btnToggleSteps.text = if (isStepsExpanded) {
            "✅ 필수 5단계 완료 (누르면 접기 ▲)"
        } else {
            "✅ 필수 5단계 완료 (누르면 다시 보기 ▼)"
        }
    }

    private fun createSectionHeader(title: String): TextView {
        return TextView(this).apply {
            text = title
            textSize = 16f
            setTextColor(Color.parseColor("#424242"))
            gravity = Gravity.START
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = 14
                bottomMargin = 12
            }
        }
    }

    private fun updateButtonAppearance(button: Button, title: String, isCompleted: Boolean) {
        button.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 20f
            if (isCompleted) {
                setColor(Color.parseColor("#E8F5E9"))
                setStroke(4, Color.parseColor("#2E7D32"))
            } else {
                setColor(Color.parseColor("#F5F5F5"))
                setStroke(3, Color.parseColor("#BDBDBD"))
            }
        }
        button.text = if (isCompleted) "✅ [완료] $title" else "⬜ [필요] $title"
        button.setTextColor(
            if (isCompleted) Color.parseColor("#1B5E20") else Color.parseColor("#212121")
        )
    }

    private fun updateOptionalButtonAppearance(button: Button, title: String, isCompleted: Boolean) {
        button.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 20f
            if (isCompleted) {
                setColor(Color.parseColor("#E8F5E9"))
                setStroke(4, Color.parseColor("#2E7D32"))
            } else {
                setColor(Color.parseColor("#FFF8E1"))
                setStroke(3, Color.parseColor("#FFB300"))
            }
        }
        button.text = if (isCompleted) "✅ [완료] $title" else "⬜ [선택] $title"
        button.setTextColor(
            if (isCompleted) Color.parseColor("#1B5E20") else Color.parseColor("#5D4037")
        )
    }

    private fun createCompactAppButton(marginEnd: Int = 14, onClick: () -> Unit): Button {
        return Button(this).apply {
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(12, 26, 12, 26)
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            ).apply {
                this.marginEnd = marginEnd
            }
            setOnClickListener { onClick() }
        }
    }

    private fun updateCompactAppButton(button: Button, appName: String, isInstalled: Boolean) {
        button.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 20f
            if (isInstalled) {
                setColor(Color.parseColor("#E3F2FD"))
                setStroke(4, Color.parseColor("#1565C0"))
            } else {
                setColor(Color.parseColor("#FFF3E0"))
                setStroke(4, Color.parseColor("#EF6C00"))
            }
        }
        button.text = if (isInstalled) "✅ $appName\n(열기)" else "📥 $appName\n(설치)"
        button.setTextColor(
            if (isInstalled) Color.parseColor("#0D47A1") else Color.parseColor("#E65100")
        )
    }

    private fun isPackageInstalled(pkg: String): Boolean {
        return packageManager.getLaunchIntentForPackage(pkg) != null
    }

    private fun openWebUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(this, "웹 브라우저를 열 수 없습니다.", Toast.LENGTH_SHORT).show()
        }
    }

    /** 타사 앱이 설치되어 있으면 실행하고, 미설치 시 Play 스토어(또는 웹) 설치 화면으로 이동합니다. */
    private fun handleAppCheckOrInstall(pkg: String, appName: String) {
        val launchIntent = packageManager.getLaunchIntentForPackage(pkg)
        if (launchIntent != null) {
            Toast.makeText(this, "$appName 앱이 설치되어 있습니다.", Toast.LENGTH_SHORT).show()
            startActivity(launchIntent)
        } else {
            Toast.makeText(this, "$appName 설치 화면으로 이동합니다.", Toast.LENGTH_SHORT).show()
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")))
            } catch (_: Exception) {
                openWebUrl("https://play.google.com/store/apps/details?id=$pkg")
            }
        }
    }

    /**
     * 접근성 권한(선택) 요청 전 개인정보 미수집 원칙 및 사이드로딩(APK) 시
     * '제한된 설정 허용' 해제 방법을 명시적으로 안내합니다.
     */
    private fun showAccessibilityDisclosureAndOpenSettings() {
        val rawMessage = """
            고령층 및 시각장애인 사용자가 말로 입력한 내용을 카카오톡, 에이닷올 등 채팅 앱의 전송 버튼(↑)을 대신 눌러 전송할 수 있도록 돕는 기능입니다.<br><br>
            모두고는 화면의 대화 내용이나 개인정보를 <b><font color='#D32F2F'>절대 수집·저장·전송하지 않으며</font></b>, 오직 <b><font color='#D32F2F'>전송 버튼을 누르는 용도</font></b>로만 사용합니다.<br><br>
            <b>[설정 방법]</b><br>
            이동하는 화면에서 <b><font color='#D32F2F'>설치된 앱(또는 다운로드한 앱) &gt; 모두고</font></b>를 선택해 스위치를 켜주세요.<br>
            <small>(휴대폰 제조사·버전에 따라 메뉴 이름이 다를 수 있습니다)</small><br><br>
            <b><font color='#D32F2F'>※ APK로 직접 설치한 경우 스위치가 회색으로 잠겨 있다면:</font></b><br>
            설정 &gt; 애플리케이션(앱) &gt; 모두고 &gt; 우측 상단 ⋮ &gt; <b><font color='#D32F2F'>'제한된 설정 허용'</font></b>을 먼저 눌러주세요.
        """.trimIndent()

        val styledMessage = Html.fromHtml(rawMessage, Html.FROM_HTML_MODE_LEGACY)

        AlertDialog.Builder(this)
            .setTitle("5단계(선택): 자동 전송 도우미 권한 안내")
            .setMessage(styledMessage)
            .setPositiveButton("동의하고 설정하기") { _, _ ->
                openAccessibilitySettingsWithHint()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    /**
     * 시스템 접근성 설정 화면을 열면서 모두고 서비스 항목을 강조 표시하도록 힌트 인텐트를 전달합니다.
     * (일부 제조사/OS 버전에서 지원하지 않을 수 있어 기본 인텐트 폴백을 포함합니다.)
     */
    private fun openAccessibilitySettingsWithHint() {
        val componentName = ComponentName(this, ModuGoSendAccessibilityService::class.java).flattenToString()
        val bundle = Bundle().apply {
            putString(":settings:fragment_args_key", componentName)
        }
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            putExtra(":settings:fragment_args_key", componentName)
            putExtra(":settings:show_fragment_args", bundle)
        }
        try {
            startActivity(intent)
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
    }

    private fun isStep1PermissionsGranted(): Boolean {
        val audioOk = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val callOk = checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        return audioOk && callOk
    }

    private fun isStep3BatteryOptimizationIgnored(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun isStep4ImeEnabled(): Boolean {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        return imm.enabledInputMethodList.any { it.packageName == packageName }
    }

    private fun isAccessibilityEnabled(): Boolean {
        val expected = ComponentName(this, ModuGoSendAccessibilityService::class.java)
        val enabledServices = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServices)
        while (splitter.hasNext()) {
            val component = ComponentName.unflattenFromString(splitter.next())
            if (component != null && component == expected) {
                return true
            }
        }
        return false
    }

    private fun isStep6ImeSelectedAsDefault(): Boolean {
        val defaultIme = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        return defaultIme?.startsWith("$packageName/") == true
    }

    private fun createStepButton(onClick: () -> Unit): Button {
        return Button(this).apply {
            textSize = 17f
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(32, 28, 32, 28)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 16 }
            setOnClickListener { onClick() }
        }
    }

    /** 필수 5단계가 모두 완료된 경우 [VoiceWakeOverlayService]를 포그라운드로 시작하고 앱을 백그라운드로 이동합니다. */
    private fun startVoiceServiceIfReady() {
        val allReady = isStep1PermissionsGranted() &&
                Settings.canDrawOverlays(this) &&
                isStep3BatteryOptimizationIgnored() &&
                isStep4ImeEnabled() &&
                isStep6ImeSelectedAsDefault()

        if (!allReady) {
            Toast.makeText(this, "필수 5단계(권한 및 키보드 설정)를 모두 완료해 주세요.", Toast.LENGTH_LONG).show()
            return
        }
        val serviceIntent = Intent(this, VoiceWakeOverlayService::class.java)
        startForegroundService(serviceIntent)
        Toast.makeText(this, "모두고가 시작되었습니다! '모두야 가자'라고 불러보세요.", Toast.LENGTH_SHORT).show()
        moveTaskToBack(true)
    }

    /**
     * 사용자 확인 후:
     * 1) 원래 키보드로 복구 시도
     * 2) 대기 상태 정리
     * 3) VoiceWakeOverlayService 종료 완료 콜백 수신 후 앱 완전 종료
     */
    private fun confirmAndExitCompletely() {
        AlertDialog.Builder(this)
            .setTitle("모두고 완전 종료")
            .setMessage("음성 도우미('모두야 가자')를 중지하고 원래 키보드로 되돌린 뒤 종료할까요?")
            .setPositiveButton("완전 종료") { _, _ ->
                // 1) 원래 키보드로 원복 시도
                restorePreviousImeOrShowPicker()

                // 2) 접근성/IME 대기 상태 정리
                ModuGoStateManager.pendingPromptText = null
                ModuGoStateManager.pendingCreatedAt = 0L

                var alreadyFinished = false
                val finishApp = {
                    if (!alreadyFinished) {
                        alreadyFinished = true
                        ModuGoStateManager.resetToIdle()
                        Toast.makeText(this, "모두고가 완전히 종료되었습니다.", Toast.LENGTH_SHORT).show()
                        finishAndRemoveTask()
                    }
                }

                // 3) VoiceWakeOverlayService에 종료 요청 후 완료 확인되면 앱 종료
                VoiceWakeOverlayService.requestShutdown {
                    runOnUiThread { finishApp() }
                }

                // 4) 혹시 콜백이 누락되더라도 1.5초 후 안전 종료
                handler.postDelayed({ finishApp() }, 1500L)
            }
            .setNegativeButton("취소", null)
            .show()
    }
}