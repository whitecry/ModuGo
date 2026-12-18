/**
 * 모두고 (ModuGo) - Accessible Custom IME Service
 *
 * 고령층 및 시각장애인이 타사 AI 앱의 입력창에 문장을 쉽게 넣고 전송할 수 있도록 돕는 가상 키보드입니다.
 * - `MainActivity` 6단계 진입 시 저장해 둔 이전 기본 키보드로 복구하는 `restorePreviousInputMethod()`를 제공합니다.
 * - `VoiceWakeOverlayService`에서 저장해 둔 `ModuGoStateManager.pendingPromptText`를 자동 주입하거나
 *   큰 글씨 버튼(`말로 입력하기`, `바로 넣기`, `지우기`, `자판 변경`, `전송`)을 제공합니다.
 */
package kr.ai.ngg.modugo

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast

class ModuGoImeService : InputMethodService() {

    private val handler = Handler(Looper.getMainLooper())
    private var isInjectingInProgress = false

    companion object {
        private const val TAG = "ModuGoIME"
        var instance: ModuGoImeService? = null

        /**
         * VoiceWakeOverlayService 등 외부에서 STT 결과를 넘길 때 호출.
         * 접근성 ON/OFF와 무관하게 대기 상태 저장 + 클립보드 백업을 동시에 수행합니다.
         */
        fun preparePendingAndClipboard(context: Context, text: String) {
            ModuGoStateManager.pendingPromptText = text
            ModuGoStateManager.pendingCreatedAt = System.currentTimeMillis()
            ModuGoStateManager.currentState = AgentState.ROUTING_AND_INJECTING

            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("ModuGoPrompt", text))
            Log.e(TAG, "대기 문장 및 클립보드 백업 완료: $text")
        }
    }

    private fun Int.dp(): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        this.toFloat(),
        resources.displayMetrics
    ).toInt()

    override fun onCreate() {
        super.onCreate()
        instance = this
        Log.e(TAG, "onCreate called")
    }

    override fun onDestroy() {
        Log.e(TAG, "onDestroy called")
        ModuGoStateManager.isImeVisible = false
        ModuGoStateManager.onImeVisibilityChanged?.invoke()
        if (instance === this) {
            instance = null
        }
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    /**
     * 설정 도우미에서 저장해 둔 이전 기본 키보드(IME)로 전환합니다.
     * 저장된 값이 없거나 전환에 실패하면 `false`를 반환합니다.
     */
    fun restorePreviousInputMethod(context: Context): Boolean {
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        val previousImeId = prefs.getString(MainActivity.KEY_PREVIOUS_IME_ID, null)
            ?.takeIf { it.isNotBlank() && !it.startsWith("$packageName/") }
            ?: return false

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                switchInputMethod(previousImeId)
                Log.e(TAG, "이전 키보드로 원복 완료 -> $previousImeId")
                true
            } catch (e: Exception) {
                Log.w(TAG, "이전 키보드 원복 실패: ${e.message}")
                false
            }
        } else {
            false
        }
    }

    override fun onCreateInputView(): View {
        Log.e(TAG, "onCreateInputView called")
        val horizontalPad = 10.dp()
        val topPad = 8.dp()
        val baseBottomPad = 12.dp()

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#222222"))
            setPadding(horizontalPad, topPad, horizontalPad, baseBottomPad)

            // 시스템 네비게이션 바(키보드 변경/숨김 아이콘 줄) 높이를 동적으로 반영
            setOnApplyWindowInsetsListener { view, insets ->
                val navBarBottom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    insets.getInsets(WindowInsets.Type.navigationBars()).bottom
                } else {
                    @Suppress("DEPRECATION")
                    insets.systemWindowInsetBottom
                }
                val safeBottom = maxOf(navBarBottom + baseBottomPad, 44.dp())
                view.setPadding(horizontalPad, topPad, horizontalPad, safeBottom)
                insets
            }

            // 상단 1: 초대형 음성 재호출 버튼
            val voiceBtn = Button(context).apply {
                text = "🎙️ 말로 입력하기 (모두고 도우미)"
                textSize = 19f
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#2E7D32"))
                setPadding(12.dp(), 12.dp(), 12.dp(), 12.dp())
                setOnClickListener {
                    Log.e(TAG, "voiceBtn clicked")
                    ModuGoStateManager.onRequestVoiceIntervention?.invoke()
                }
            }
            addView(
                voiceBtn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 8.dp() }
            )

            // 상단 2: 클립보드/대기 문장 즉시 붙여넣기 보조 버튼
            val pasteBtn = Button(context).apply {
                text = "📋 방금 말한 내용 바로 넣기"
                textSize = 17f
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#EF6C00"))
                setPadding(12.dp(), 10.dp(), 12.dp(), 10.dp())
                setOnClickListener {
                    Log.e(TAG, "pasteBtn clicked")
                    forcePasteFromPendingOrClipboard()
                }
            }
            addView(
                pasteBtn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 8.dp() }
            )

            // 하단: 필수 제어 버튼 (지우기 / 자판 변경 / 전송)
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }

            row.addView(createActionKey("⬅ 지우기", "#424242") {
                val ic = currentInputConnection
                Log.e(TAG, "지우기 실행! ic=${ic != null}, pkg=${currentInputEditorInfo?.packageName}")
                if (ic == null) return@createActionKey

                val selectedText = ic.getSelectedText(0)
                if (!selectedText.isNullOrEmpty()) {
                    ic.commitText("", 1)
                } else {
                    val delOk = ic.deleteSurroundingText(1, 0)
                    Log.e(TAG, "deleteSurroundingText=$delOk")
                    if (!delOk) {
                        sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
                    }
                }
            })

            row.addView(createActionKey("🌐 자판 변경", "#424242") {
                // 1순위: 설정 도우미에서 저장해 둔 이전 키보드로 복구
                if (restorePreviousInputMethod(this@ModuGoImeService)) {
                    return@createActionKey
                }

                // 2순위: 저장된 값이 없으면 다른 활성 키보드로 전환 또는 피커 표시
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                val enabledList = imm.enabledInputMethodList
                Log.e(TAG, "자판 변경 실행! enabledIMEs=${enabledList.map { it.packageName }}")

                val otherIme = enabledList.firstOrNull { imeInfo ->
                    imeInfo.packageName != packageName &&
                            !imeInfo.packageName.contains("tts", ignoreCase = true) &&
                            !imeInfo.packageName.contains("voice", ignoreCase = true)
                }

                if (otherIme != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    Log.e(TAG, "switchInputMethod -> ${otherIme.id}")
                    switchInputMethod(otherIme.id)
                } else {
                    Log.e(TAG, "showInputMethodPicker 호출")
                    handler.post { imm.showInputMethodPicker() }
                }
            })

            row.addView(createActionKey("전송 ↵", "#1565C0", marginEndDp = 0) {
                Log.e(TAG, "전송 실행!")
                submitCurrentInput()
            })

            addView(row)
        }
    }

    private fun createActionKey(
        label: String,
        colorHex: String,
        marginEndDp: Int = 6,
        onClick: () -> Unit
    ): Button {
        return Button(this).apply {
            text = label
            textSize = 17f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor(colorHex))
            setPadding(6.dp(), 12.dp(), 6.dp(), 12.dp())
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            ).apply {
                marginEnd = marginEndDp.dp()
            }
            setOnTouchListener { v, event ->
                Log.e(TAG, "touch [$label] action=${event.action}")
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        v.alpha = 0.7f
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        v.alpha = 1.0f
                        onClick()
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        v.alpha = 1.0f
                        true
                    }
                    else -> false
                }
            }
        }
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        if (attribute != null && attribute.inputType != EditorInfo.TYPE_NULL) {
            tryInjectPendingPrompt()
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        ModuGoStateManager.isImeVisible = true
        ModuGoStateManager.onImeVisibilityChanged?.invoke()
        tryInjectPendingPrompt()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        ModuGoStateManager.isImeVisible = false
        ModuGoStateManager.onImeVisibilityChanged?.invoke()
    }

    // 접근성이 꺼져 있어도 사용자가 입력란을 포커스하면 자동 주입
    fun tryInjectPendingPrompt(attempt: Int = 0, onComplete: (() -> Unit)? = null) {
        if (ModuGoStateManager.currentState != AgentState.ROUTING_AND_INJECTING) {
            onComplete?.invoke()
            return
        }

        // 1. 만료 체크 (30초가 지났으면 자동 초기화)
        if (!ModuGoStateManager.isPendingValid(30_000L)) {
            ModuGoStateManager.resetToIdle()
            onComplete?.invoke()
            return
        }

        // 2. 타깃 앱/브라우저 검증
        val currentPkg = currentInputEditorInfo?.packageName
        if (!ModuGoStateManager.isTargetPackage(currentPkg)) {
            onComplete?.invoke()
            return
        }

        val textToInject = ModuGoStateManager.pendingPromptText ?: run {
            onComplete?.invoke()
            return
        }
        if (isInjectingInProgress && attempt == 0) return

        isInjectingInProgress = true

        handler.postDelayed({
            val ic = currentInputConnection
            if (ic != null) {
                val committed = ic.commitText(textToInject, 1)
                if (committed) {
                    ModuGoStateManager.pendingPromptText = null
                    ModuGoStateManager.pendingCreatedAt = 0L
                    ModuGoStateManager.currentState = AgentState.DELEGATED_TO_TARGET_AI
                    isInjectingInProgress = false
                    onComplete?.invoke()

                    // 접근성 서비스가 켜져 있으면 600ms 뒤 자동 전송 시도
                    handler.postDelayed({
                        submitCurrentInput()
                    }, 600L)
                    return@postDelayed
                }
            }

            if (attempt < 5) {
                tryInjectPendingPrompt(attempt + 1, onComplete)
            } else {
                isInjectingInProgress = false
                onComplete?.invoke()
            }
        }, 250L)
    }

    // 수동 버튼 클릭 시 대기 텍스트 또는 클립보드 내용 즉시 주입
    private fun forcePasteFromPendingOrClipboard() {
        val ic = currentInputConnection ?: return
        val pending = ModuGoStateManager.pendingPromptText
        if (!pending.isNullOrEmpty()) {
            ModuGoStateManager.pendingPromptText = null
            ModuGoStateManager.pendingCreatedAt = 0L
            ModuGoStateManager.currentState = AgentState.DELEGATED_TO_TARGET_AI
            ic.commitText(pending, 1)
            handler.postDelayed({ submitCurrentInput() }, 300L)
            return
        }

        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clipText = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
        if (!clipText.isNullOrEmpty()) {
            ic.commitText(clipText, 1)
            handler.postDelayed({ submitCurrentInput() }, 300L)
        } else {
            Toast.makeText(this, "넣을 내용이 없습니다.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun submitCurrentInput() {
        val ic = currentInputConnection ?: return
        val ei = currentInputEditorInfo
        val pkg = ei?.packageName
        val imeOptions = ei?.imeOptions ?: 0
        val editorActionId = imeOptions and EditorInfo.IME_MASK_ACTION
        val isMultiLine = ((ei?.inputType ?: 0) and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0

        Log.e(TAG, "TrySend | pkg=$pkg, actionId=$editorActionId, multiLine=$isMultiLine")

        // 1. multiLine 채팅 앱 -> 접근성 서비스가 켜져 있으면 전송 버튼 자동 클릭
        if (editorActionId == EditorInfo.IME_ACTION_NONE && isMultiLine) {
            val accService = ModuGoSendAccessibilityService.instance
            if (accService != null) {
                val clicked = accService.clickSendButton(pkg)
                if (clicked) return
            } else {
                Log.w(TAG, "AccessibilityService가 비활성화 상태 -> 사용자 수동 전송 안내")
                Toast.makeText(this, "우측 전송(↑) 버튼을 눌러주세요.", Toast.LENGTH_SHORT).show()
                return
            }
            return
        }

        // 2. 그 외 일반 입력창은 기존 IME 액션 수행
        if (editorActionId != EditorInfo.IME_ACTION_NONE &&
            editorActionId != EditorInfo.IME_ACTION_UNSPECIFIED
        ) {
            if (ic.performEditorAction(editorActionId)) return
        }

        if (ic.performEditorAction(EditorInfo.IME_ACTION_SEND)) return
        if (ic.performEditorAction(EditorInfo.IME_ACTION_GO)) return
        if (ic.performEditorAction(EditorInfo.IME_ACTION_SEARCH)) return

        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
    }
}