/**
 * 모두고 (ModuGo) - Initial Setup Helper & Quick-Launch Dashboard Activity
 *
 * 앱 실행 진입점으로, 고령층 및 시각장애인 사용자가 백그라운드 음성 도우미를
 * 정상적으로 사용할 수 있도록 5개 필수설정(+ 5단계 선택: 접근성) 권한/설정을 단계별로 안내합니다.
 *
 * [주요 기능 섹션]
 * 1. 상태별 2단계 화면 분리 (allReady 기준)
 *    - 설정 중(allReady == false): "초기 설정 도우미" (설정 버튼, 앱 바로가기, 온디바이스 AI, 안내 보기)
 *    - 설정 완료(allReady == true): "빠른 실행 메뉴" (설정 자동 접힘 + 큰 버튼 바로가기 + 피드백 보내기 노출)
 * 2. 5개 필수설정 및 키보드 설정 (마이크/전화, 오버레이, 배터리 예외, IME 활성화, 접근성[선택], 기본 IME 선택)
 *    - 6단계 선택 시 이전 기본 키보드 ID를 저장해 완전 종료 시 원래 키보드로 복구합니다.
 * 3. 자주 쓰는 큰 버튼 바로가기 (2열 그리드: 전화, KTX, 식당, 증명서, 부동산, 쇼핑, 병원 예약)
 *    - 피드백 보내기는 하단 별도 섹션(섹션 5)에 배치되어 있으므로 퀵메뉴에서는 제외합니다.
 *    - 마지막 줄의 홀수 버튼('병원 예약')은 빈 스페이서로 1열 폭에 맞춥니다.
 * 4. AI 서비스 앱/웹 바로가기 (SKT 에이닷올, KT 이음큐브, 카카오톡 설치 확인 및 실행)
 *    - 해상도/폴드 화면에 상관없이 버튼 높이가 같도록 MATCH_PARENT를 적용하고,
 *      서비스명이 한 줄에 들어가도록 자동 글자 크기 조절(AutoSize)을 적용합니다.
 * 5. 온디바이스 AI(Gemini Nano) 상태 확인, 모델 다운로드 트리거, 문장 정제 요약 안내 및 STT 인터넷 전송 고지문 보기
 * 6. 로컬에 누적된 사용자 피드백 일괄 전송 (GitHub Issue 프리필 방식)
 * 7. 완전 종료 버튼(btnExit): 피드백 섹션과 구분되는 상단 섹션 헤더를 포함하며,
 *    VoiceWakeOverlayService 실행 상태(isRunning)와 연동되어 종료 시 이전 키보드 원복 및
 *    서비스 완전 종료 핸드셰이크를 수행합니다.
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
import android.util.TypedValue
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

    // ── 타이틀 및 요약 ──
    private lateinit var titleText: TextView
    private lateinit var summaryText: TextView

    // ── 단계별 설정 버튼 ──
    private lateinit var btnStep1: Button // 필수: 마이크 및 전화 권한
    private lateinit var btnStep2: Button // 필수: 다른 앱 위에 표시(오버레이)
    private lateinit var btnStep3: Button // 필수: 배터리 최적화 제외
    private lateinit var btnStep4: Button // 필수: '모두고 쉬운 키보드' 활성화
    private lateinit var btnStep5: Button // 선택: 자동 메뉴이동/전송 도우미(접근성 서비스)
    private lateinit var btnStep6: Button // 필수: 기본 키보드로 '모두고' 선택

    // ── 설정 섹션 접기/펼치기 UI 상태 ──
    private lateinit var stepsContainer: LinearLayout
    private lateinit var btnToggleSteps: Button
    private var isStepsExpanded = true
    private var hasAutoCollapsedOnce = false

    // ── 상태별 조건부 노출 컨테이너 (allReady == true일 때만 노출) ──
    private lateinit var quickMenusContainer: LinearLayout
    private lateinit var feedbackContainer: LinearLayout

    // ── 3사 연동 앱/웹 바로가기 버튼 (가로 1줄 배치) ──
    private lateinit var btnAppSkt: Button
    private lateinit var btnAppKt: Button
    private lateinit var btnAppKakao: Button

    // ── 온디바이스 AI (Gemini Nano) 상태 및 다운로드 UI ──
    private lateinit var nanoStatusText: TextView
    private lateinit var btnDownloadNano: Button

    // ── 안내 보기 / 피드백 일괄 전송 / 완전 종료 / 하단 고정 시작 버튼 ──
    private lateinit var btnNotice: Button
    private lateinit var btnSendFeedback: Button
    private lateinit var exitContainer: LinearLayout
    private lateinit var btnExit: Button
    private lateinit var btnStart: Button

    private val handler = Handler(Looper.getMainLooper())

    companion object {
        private const val PKG_SKT = "com.skt.nugu.apollo"
        private const val URL_KT_EEUMCUBE = "https://ax.kt.com/eeumcube"
        private const val PKG_KAKAO = "com.kakao.talk"

        // 이전 기본 키보드 저장용
        const val PREFS_NAME = "modugo_prefs"
        const val KEY_PREVIOUS_IME_ID = "previous_ime_id"

        // GitHub 저장소 정보 (포크/공개 배포 시 실제 소유자 및 저장소명으로 교체)
        private const val GITHUB_OWNER = "YOUR_GITHUB_ID"
        private const val GITHUB_REPO = "modugo"

        // 수정: 상단 상태 문구와 아이콘이 중복되지 않도록 앞의 ✨ 아이콘 제거
        private const val TEXT_NANO_GUIDE =
            "Gemini Nano는 기기 내부(온디바이스)에서 동작하여 외부 서버 전송 없이 " +
                    "말의 추임새('어', '음', '그' 등)를 지우고 자연스럽게 정리합니다.\n" +
                    "(※ 미지원 기기는 기본 규칙 정제로 자동 동작합니다.)"

        // 음성 인식(STT) 인터넷 전송 및 AI 처리 통합 고지문 (VAD 항목 제외)
        private const val TEXT_VOICE_AND_AI_NOTICE = """
            <b>[음성 인식(STT) 및 AI 문장 정리 안내]</b><br><br>
            <b>1. 음성-텍스트 변환 (STT)</b><br>
            • 호출어('모두야 가자') 감지 및 명령어 변환 시 안드로이드 공식 음성 인식 서비스(SpeechRecognizer)를 사용합니다.<br>
            • 기기 설정(오프라인 음성 데이터 미설치 등)에 따라 <b><font color='#D32F2F'>음성 데이터가 인터넷을 통해 음성 인식 제공자(Google 등)의 서버로 전송</font></b>될 수 있습니다.<br><br>
            <b>2. 문장 정리 (Gemini Nano)</b><br>
            • 변환된 텍스트는 기기 내부(온디바이스)의 Gemini Nano 모델로 다듬어지며, 외부 AI 서버로 별도 전송되지 않습니다. (미지원 기기는 기본 규칙 정제 사용)<br><br>
            <b>3. 외부 AI 에이전트 전달</b><br>
            • 최종 정리된 요청 문장만 사용자가 선택한 앱(에이닷올, 톡톡박사, 이음큐브 등)으로 전달됩니다.
        """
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

            // 타이틀 (5개 필수설정 완료 여부에 따라 '초기 설정 도우미' <-> '빠른 실행 메뉴' 전환)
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
                // 수정: '필수 5단계' -> '5개 필수설정'
                text = "✅ 5개 필수설정 완료 (누르면 다시 보기 ▼)"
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

            // 5단계(선택): 자동 메뉴이동/전송 도우미(접근성 서비스) - 사전 고지 다이얼로그 후 이동
            btnStep5 = createStepButton {
                if (!isAccessibilityEnabled()) {
                    showAccessibilityDisclosureAndOpenSettings()
                } else {
                    Toast.makeText(context, "이미 자동 메뉴이동/전송 도우미가 켜져 있습니다.", Toast.LENGTH_SHORT).show()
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

            // ── 섹션 2: 자주 쓰는 큰 버튼 바로가기 (allReady == true일 때만 노출) ──
            quickMenusContainer = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            quickMenusContainer.addView(createSectionHeader("⚡ 자주 쓰는 큰 버튼 바로가기"))

            // 수정: '병원 예약' 복구 (피드백은 하단 섹션 5에 있으므로 퀵메뉴에서는 제외 유지)
            val quickMenus = listOf(
                "📞 전화 대신 걸기" to "전화 대신 걸어줘",
                "🚄 KTX 예매·결제" to "KTX 예매해줘",
                "🍽️ 식당 예약" to "식당 예약해줘",
                "📄 증명서 발급" to "주민등록등본 발급해줘",
                "🏠 부동산 검색" to "부동산 매물 찾아줘",
                "👕 쇼핑 검색" to "의류 쇼핑 검색해줘",
                "🏥 병원 예약" to "병원 예약해줘"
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
                    val btn = Button(context).apply {
                        text = label
                        textSize = 16f
                        setTextColor(Color.parseColor("#0D47A1"))
                        setPadding(12, 26, 12, 26)
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = 20f
                            setColor(Color.parseColor("#E3F2FD"))
                            setStroke(3, Color.parseColor("#1976D2"))
                        }
                        layoutParams = LinearLayout.LayoutParams(
                            0,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            1f
                        ).apply {
                            // 수정: 1개만 남은 줄에서도 앞 컬럼 폭과 동일하게 맞도록 오른쪽 여백 고정
                            if (idx == 0) marginEnd = 12
                        }
                        setOnClickListener {
                            val route = IntentRouter.refineAndClassify(samplePrompt)
                            IntentRouter.executeRoute(this@MainActivity, route)
                        }
                    }
                    row.addView(btn)
                }
                // 추가: 마지막 줄에 버튼이 1개('병원 예약')만 있을 때 우측 빈 스페이서를 추가해 폭 정렬
                if (pair.size == 1) {
                    val spacer = View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(0, 0, 1f)
                    }
                    row.addView(spacer)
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
                // 수정: 'SKT 에이닷' -> 'SKT 에이닷올'
                handleAppCheckOrInstall(PKG_SKT, "SKT 에이닷올")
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
                setPadding(0, 0, 0, 8)
            }
            addView(nanoStatusText)

            // 추가: Gemini Nano 문장 정제 요약 안내 박스 복구 (변수 참조)
            addView(TextView(context).apply {
                text = TEXT_NANO_GUIDE
                textSize = 14f
                setTextColor(Color.parseColor("#616161"))
                setPadding(16, 12, 16, 16)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 16f
                    setColor(Color.parseColor("#F5F5F5"))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 12 }
            })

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

            // ── 음성 인식(STT) 및 AI 처리 고지문 보기 버튼 ──
            btnNotice = Button(context).apply {
                text = "ℹ️ 음성 인식 및 AI 처리 안내 보기"
                textSize = 15f
                setTextColor(Color.parseColor("#37474F"))
                setPadding(16, 20, 16, 20)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 18f
                    setColor(Color.parseColor("#ECEFF1"))
                    setStroke(2, Color.parseColor("#B0BEC5"))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 16 }
                setOnClickListener {
                    showVoiceAndAiNoticeDialog()
                }
            }
            addView(btnNotice)

            // ── 섹션 5: 쌓인 피드백 일괄 전송 (allReady == true일 때만 노출) ──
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
                ).apply { bottomMargin = 16 }
                setOnClickListener {
                    showFeedbackBatchDialog()
                }
            }
            feedbackContainer.addView(btnSendFeedback)
            addView(feedbackContainer)

            // ── 섹션 6: 완전 종료 버튼 (스크롤 영역 하단에 아웃라인 스타일로 분리 배치) ──
            exitContainer = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = 8
                    bottomMargin = 24
                }
            }
            // 추가: 피드백 보내기 섹션과 명확히 구분되도록 다른 섹션과 동일한 헤더 타이틀 추가
            exitContainer.addView(createSectionHeader("🛑 앱 완전 종료"))

            btnExit = Button(context).apply {
                text = "🛑 모두고 완전 종료 (키보드 원복)"
                textSize = 16f
                setTextColor(Color.parseColor("#C62828"))
                setPadding(16, 24, 16, 24)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 18f
                    setColor(Color.WHITE)
                    setStroke(3, Color.parseColor("#E53935"))
                }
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

        // ── 하단 고정 영역 (Sticky Footer): 음성 도우미 시작 버튼 ──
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

        // VoiceWakeOverlayService 실행/종료 상태 변화에 맞춰 종료 버튼 UI 갱신
        VoiceWakeOverlayService.onRunningStateChanged = {
            runOnUiThread { updateExitButtonState() }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshAllStepStatuses()
        refreshFeedbackButton()
        updateExitButtonState()
        checkNanoStatusUI()
    }

    override fun onDestroy() {
        VoiceWakeOverlayService.onRunningStateChanged = null
        super.onDestroy()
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

    /** 음성 인식(STT) 및 온디바이스 AI 처리 안내 다이얼로그를 표시합니다. */
    private fun showVoiceAndAiNoticeDialog() {
        val styledMessage = Html.fromHtml(TEXT_VOICE_AND_AI_NOTICE.trimIndent(), Html.FROM_HTML_MODE_LEGACY)
        AlertDialog.Builder(this)
            .setTitle("음성 인식 및 AI 처리 안내")
            .setMessage(styledMessage)
            .setPositiveButton("확인", null)
            .show()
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

    /** VoiceWakeOverlayService 실행 여부에 따라 완전 종료 버튼 활성화 상태를 갱신합니다. */
    private fun updateExitButtonState() {
        val running = VoiceWakeOverlayService.isRunning
        btnExit.isEnabled = running
        btnExit.alpha = if (running) 1.0f else 0.45f
        btnExit.text = if (running) {
            "🛑 모두고 완전 종료 (키보드 원복)"
        } else {
            "모두고 음성 도우미가 실행 중이 아닙니다"
        }
    }

    /** 완전 종료 확인 후 ① 이전 키보드 복구 → ② 대기 상태 정리 → ③ 서비스 종료 콜백 후 앱 종료 */
    private fun confirmAndExitCompletely() {
        AlertDialog.Builder(this)
            .setTitle("모두고 완전 종료")
            .setMessage("음성 도우미('모두야 가자')를 중지하고 원래 키보드로 되돌린 뒤 종료할까요?")
            .setPositiveButton("완전 종료") { _, _ ->
                // 1) 원래 키보드로 원복 시도
                restorePreviousImeOrShowPicker()

                // 2) 대기 상태 정리
                ModuGoStateManager.pendingPromptText = null
                ModuGoStateManager.pendingCreatedAt = 0L

                var finished = false
                val finishTask = {
                    if (!finished) {
                        finished = true
                        ModuGoStateManager.resetToIdle()
                        Toast.makeText(this, "모두고가 완전히 종료되었습니다.", Toast.LENGTH_SHORT).show()
                        finishAndRemoveTask()
                    }
                }

                // 1.5초 안전 타임아웃
                handler.postDelayed({ finishTask() }, 1500L)

                // 3) VoiceWakeOverlayService 완전 종료 핸드셰이크
                VoiceWakeOverlayService.requestShutdown {
                    runOnUiThread { finishTask() }
                }
            }
            .setNegativeButton("취소", null)
            .show()
    }

    /** 로컬 [FeedbackStore]에 누적된 긍정/부정 건수를 버튼 라벨에 반영합니다. */
    private fun refreshFeedbackButton() {
        val pos = FeedbackStore.getPositiveCount(this)
        val neg = FeedbackStore.getNegativeCount(this)
        btnSendFeedback.text = "📤 쌓인 피드백 보내기 (👍 $pos / 👎 $neg)"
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
                // [방식 B] 서버 없이 GitHub Issue 작성 화면을 내용과 함께 열기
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
        updateOptionalButtonAppearance(
            btnStep5,
            "5단계: 자동 메뉴이동/전송 도우미(접근성) 켜기",
            step5Done,
            uncheckedSubtitle = "<br><b><font color='#D32F2F'>(미사용 시 메뉴이동/전송은 직접 조작 필요)</font></b>"
        )
        updateButtonAppearance(btnStep6, "6단계: 기본 키보드로 '모두고' 선택", step6Done)

        val sktInstalled = isPackageInstalled(PKG_SKT)
        val kakaoInstalled = isPackageInstalled(PKG_KAKAO)

        // 수정: 3개 버튼 모두 한 줄에 표시되도록 내부 줄바꿈(\n) 제거
        updateCompactAppButton(btnAppSkt, "SKT 에이닷올", sktInstalled)
        updateCompactAppButton(btnAppKakao, "카카오톡", kakaoInstalled)

        btnAppKt.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 20f
            setColor(Color.parseColor("#E3F2FD"))
            setStroke(4, Color.parseColor("#1565C0"))
        }
        // 수정: SKT 에이닷올, 카카오톡 버튼과 높이 및 문구를 통일하기 위해 (열기) 추가
        btnAppKt.text = "🌐 KT 이음큐브\n(열기)"
        btnAppKt.setTextColor(Color.parseColor("#0D47A1"))

        val completedCount = listOf(step1Done, step2Done, step3Done, step4Done, step6Done).count { it }
        val allReady = completedCount == 5

        // 5개 필수설정 완료 여부에 따른 2단계 화면 분리 ('초기 설정 도우미' <-> '빠른 실행 메뉴')
        titleText.text = if (allReady) {
            "모두고 (ModuGo)\n빠른 실행 메뉴"
        } else {
            "모두고 (ModuGo)\n초기 설정 도우미"
        }
        quickMenusContainer.visibility = if (allReady) View.VISIBLE else View.GONE
        feedbackContainer.visibility = if (allReady) View.VISIBLE else View.GONE

        // 5개 필수설정 완료 시 최초 1회 자동 접기 처리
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

        // 수정: 5단계(선택)와 명확히 구분되도록 '[선택] 5단계 미설정 시'로 문구 변경
        summaryText.text = if (allReady) {
            if (step5Done) {
                "🎉 모든 설정이 끝났습니다! 아래 시작 버튼을 누르세요."
            } else {
                Html.fromHtml(
                    "🎉 5개 필수설정 완료! 바로 시작할 수 있지만,<br>" +
                            "<b><font color='#D32F2F'>[선택] 5단계 미설정 시 메뉴이동/전송은 직접 조작해야 합니다.</font></b>",
                    Html.FROM_HTML_MODE_LEGACY
                )
            }
        } else {
            "5개 필수설정 중 ${completedCount}개 완료 (회색 버튼을 눌러 설정하세요)"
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
        // 수정: '필수 5단계' -> '5개 필수설정'
        btnToggleSteps.text = if (isStepsExpanded) {
            "✅ 5개 필수설정 완료 (누르면 접기 ▲)"
        } else {
            "✅ 5개 필수설정 완료 (누르면 다시 보기 ▼)"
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

    private fun updateOptionalButtonAppearance(
        button: Button,
        title: String,
        isCompleted: Boolean,
        uncheckedSubtitle: String = ""
    ) {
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
        button.text = if (isCompleted) {
            "✅ [완료] $title"
        } else {
            Html.fromHtml("⬜ [선택] $title$uncheckedSubtitle", Html.FROM_HTML_MODE_LEGACY)
        }
        button.setTextColor(
            if (isCompleted) Color.parseColor("#1B5E20") else Color.parseColor("#5D4037")
        )
    }

    private fun createCompactAppButton(marginEnd: Int = 14, onClick: () -> Unit): Button {
        return Button(this).apply {
            textSize = 15f
            gravity = Gravity.CENTER
            maxLines = 2
            // 수정: 좌우 여백을 줄이고 자동 글자 크기 축소를 적용해 좁은 화면에서도 이름이 한 줄로 유지되도록 개선
            setPadding(8, 24, 8, 24)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                setAutoSizeTextTypeUniformWithConfiguration(
                    11,
                    15,
                    1,
                    TypedValue.COMPLEX_UNIT_SP
                )
            }
            // 수정: 폴드 및 다양한 해상도에서 줄바꿈이 달라져도 3개 버튼 높이가 동일하도록 MATCH_PARENT 적용
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.MATCH_PARENT,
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
            고령층 및 시각장애인 사용자가 말로 입력한 내용을 카카오톡, 에이닷올 등 연동 앱에서 <b>메뉴이동/전송</b>할 수 있도록 돕는 <b>선택 기능</b>입니다.<br><br>
            <b><font color='#E65100'>※ 이 기능을 켜지 않아도 앱을 쓸 수 있지만, 메뉴이동/전송(채팅방·메뉴 진입 및 전송 버튼 클릭)은 사용자가 직접 조작해야 합니다.</font></b><br><br>
            모두고는 화면의 대화 내용이나 개인정보를 <b><font color='#D32F2F'>절대 수집·저장·전송하지 않으며</font></b>, 오직 <b><font color='#D32F2F'>메뉴이동/전송을 돕는 용도</font></b>로만 사용합니다.<br><br>
            <b>[설정 방법]</b><br>
            이동하는 화면에서 <b><font color='#D32F2F'>설치된 앱(또는 다운로드한 앱) &gt; 모두고</font></b>를 선택해 스위치를 켜주세요.<br>
            <small>(휴대폰 제조사·버전에 따라 메뉴 이름이 다를 수 있습니다)</small><br><br>
            <b><font color='#D32F2F'>※ APK로 직접 설치한 경우 스위치가 회색으로 잠겨 있다면:</font></b><br>
            설정 &gt; 애플리케이션(앱) &gt; 모두고 &gt; 우측 상단 ⋮ &gt; <b><font color='#D32F2F'>'제한된 설정 허용'</font></b>을 먼저 눌러주세요.
        """.trimIndent()

        val styledMessage = Html.fromHtml(rawMessage, Html.FROM_HTML_MODE_LEGACY)

        AlertDialog.Builder(this)
            .setTitle("5단계(선택): 자동 메뉴이동/전송 도우미 안내")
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

    /** 5개 필수설정이 모두 완료된 경우 [VoiceWakeOverlayService]를 포그라운드로 시작하고 앱을 백그라운드로 이동합니다. */
    private fun startVoiceServiceIfReady() {
        val allReady = isStep1PermissionsGranted() &&
                Settings.canDrawOverlays(this) &&
                isStep3BatteryOptimizationIgnored() &&
                isStep4ImeEnabled() &&
                isStep6ImeSelectedAsDefault()

        if (!allReady) {
            // 수정: '필수 5단계' -> '5개 필수설정'
            Toast.makeText(this, "5개 필수설정(권한 및 키보드 설정)을 모두 완료해 주세요.", Toast.LENGTH_LONG).show()
            return
        }
        val serviceIntent = Intent(this, VoiceWakeOverlayService::class.java)
        startForegroundService(serviceIntent)
        Toast.makeText(this, "모두고가 시작되었습니다! '모두야 가자'라고 불러보세요.", Toast.LENGTH_SHORT).show()
        moveTaskToBack(true)
    }
}