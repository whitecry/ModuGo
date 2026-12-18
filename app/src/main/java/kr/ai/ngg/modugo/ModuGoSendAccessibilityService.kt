/**
 * 모두고 (ModuGo) - On-Demand Accessibility Service for Auto-Injection & Send
 *
 * 고령층 및 시각장애인이 채팅 앱의 전송 버튼(↑)을 직접 찾기 어려운 문제를 돕는 보조 서비스입니다.
 *
 * [개인정보 보호 원칙]
 * - [onAccessibilityEvent]를 의도적으로 비워두어 화면 내용을 상시 수집·저장하지 않습니다.
 * - 오직 [VoiceWakeOverlayService] 또는 [ModuGoImeService]에서 명시적으로 호출할 때만 1회성으로 동작합니다.
 */
package kr.ai.ngg.modugo

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class ModuGoSendAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())

    companion object {
        private const val TAG = "ModuGoAcc"

        /** 외부 서비스에서 접근성 활성화 여부 확인 및 호출을 위한 전역 인스턴스 */
        var instance: ModuGoSendAccessibilityService? = null

        /** 채팅 앱 전송 버튼을 식별하기 위한 다국어/유사 라벨 목록 */
        private val SEND_LABELS = listOf("전송", "보내기", "Send", "send", "질문", "입력 완료", "보내기 버튼")

        /** 카카오톡 하단 '채팅' 탭을 식별하기 위한 라벨 목록 */
        private val KAKAO_CHAT_TAB_LABELS = listOf("채팅", "Chats")

        /** 에이닷올 홈 화면의 좌측 상단 메뉴 버튼 라벨 */
        private val ADOT_MENU_BUTTON_LABELS = listOf("메뉴", "Menu")

        /** 에이닷올 홈 화면에서 실제 입력창(EditText)을 여는 가짜 입력 버튼 라벨 */
        private val ADOT_PROMPT_BUTTON_LABELS = listOf("에이닷올에게 물어보세요", "물어보세요")
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.e(TAG, "ModuGoSendAccessibilityService 연결됨")
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 상시 수집하지 않고 ModuGoImeService / VoiceWakeOverlayService에서 호출할 때만 1회성으로 동작
    }

    override fun onInterrupt() {}

    /**
     * 입력란을 손으로 클릭하지 않고도 STT 텍스트를 바로 넣고, 필요 시 전송 버튼까지 클릭합니다.
     *
     * [특정 메뉴/채팅방 자동 진입 지원]
     * - [targetMenuKeywords]가 지정된 경우(예: 에이닷올 `"기차 예매 (BETA)"`, `"기차 예매"`, `"KTX"`),
     *   1) 현재 화면에 메뉴가 보이면 클릭
     *   2) 안 보이면 `desc='메뉴'`(햄버거 버튼)를 먼저 열어 재탐색
     * - [targetChatRoomTitle]이 지정된 경우(예: 카카오톡 `"모두의 AI 톡톡박사"`),
     *   3단계(현재 방 확인 → 뒤로 가기 → 채팅 탭/목록 클릭)로 진입합니다.
     *
     * 1차: `ACTION_SET_TEXT`로 직접 주입 (성공 시 대기 상태 정리 후 500ms 뒤 전송 버튼 클릭)
     * 2차 폴백: `ACTION_SET_TEXT`가 막히거나 `EditText`가 버튼 뒤에 숨겨진 경우
     *          좌표/버튼 터치로 키보드를 올려 [ModuGoImeService.onStartInputView]가 주입하도록 유도합니다.
     */
    fun injectTextAndSend(
        targetPkg: String?,
        text: String,
        autoSend: Boolean = true,
        targetChatRoomTitle: String? = null,
        targetMenuKeywords: List<String>? = null,
        roomRetryCount: Int = 0,
        hasAttemptedMenuDrawer: Boolean = false,
        hasAttemptedMenuOpen: Boolean = false,
        onResult: ((Boolean) -> Unit)? = null
    ) {
        Log.e(
            TAG,
            "▶ injectTextAndSend 호출 | targetPkg=$targetPkg | room='$targetChatRoomTitle' | menu=$targetMenuKeywords | drawer=$hasAttemptedMenuDrawer | open=$hasAttemptedMenuOpen | retry=$roomRetryCount | text='$text'"
        )

        val root = rootInActiveWindow ?: run {
            Log.e(TAG, "injectTextAndSend: rootInActiveWindow is null")
            onResult?.invoke(false)
            return
        }

        val activePkg = root.packageName?.toString()
        Log.e(TAG, "현재 활성 패키지: activePkg=$activePkg (targetPkg=$targetPkg)")

        if (!targetPkg.isNullOrEmpty() && activePkg != targetPkg) {
            Log.w(TAG, "injectTextAndSend 패키지 불일치: active=$activePkg, target=$targetPkg")
            onResult?.invoke(false)
            return
        }

        // [에이닷올 등] 특정 하위 메뉴(예: "기차 예매 (BETA)") 자동 클릭
        if (!targetMenuKeywords.isNullOrEmpty() && !hasAttemptedMenuOpen) {
            val menuNode = findAnyTextNode(root, targetMenuKeywords)
            if (menuNode != null) {
                val rect = Rect()
                menuNode.getBoundsInScreen(rect)
                val clicked = clickNodeByGestureOrParent(menuNode)
                Log.e(
                    TAG,
                    "타깃 메뉴($targetMenuKeywords) 발견 -> 클릭 결과=$clicked | text='${menuNode.text}' | desc='${menuNode.contentDescription}' | bounds=$rect"
                )
                handler.postDelayed({
                    injectTextAndSend(
                        targetPkg = targetPkg,
                        text = text,
                        autoSend = autoSend,
                        targetChatRoomTitle = targetChatRoomTitle,
                        targetMenuKeywords = targetMenuKeywords,
                        roomRetryCount = roomRetryCount,
                        hasAttemptedMenuDrawer = hasAttemptedMenuDrawer,
                        hasAttemptedMenuOpen = true,
                        onResult = onResult
                    )
                }, 900L)
                return
            } else if (!hasAttemptedMenuDrawer) {
                // 현재 화면에 메뉴 항목이 없으면 좌측 상단 '메뉴'(햄버거 버튼)를 먼저 열어 재탐색
                val drawerBtn = findAnyTextNode(root, ADOT_MENU_BUTTON_LABELS)
                if (drawerBtn != null) {
                    val rect = Rect()
                    drawerBtn.getBoundsInScreen(rect)
                    val clicked = clickNodeByGestureOrParent(drawerBtn)
                    Log.e(
                        TAG,
                        "타깃 메뉴 미발견 -> '메뉴' 버튼 자동 클릭 결과=$clicked | desc='${drawerBtn.contentDescription}' | bounds=$rect"
                    )
                    handler.postDelayed({
                        injectTextAndSend(
                            targetPkg = targetPkg,
                            text = text,
                            autoSend = autoSend,
                            targetChatRoomTitle = targetChatRoomTitle,
                            targetMenuKeywords = targetMenuKeywords,
                            roomRetryCount = roomRetryCount,
                            hasAttemptedMenuDrawer = true,
                            hasAttemptedMenuOpen = false,
                            onResult = onResult
                        )
                    }, 800L)
                    return
                } else {
                    Log.w(TAG, "현재 화면에서 타깃 메뉴($targetMenuKeywords) 및 '메뉴' 버튼을 찾지 못함 -> 노드 덤프 시작")
                    dumpNodeTree(root)
                }
            } else {
                Log.w(TAG, "메뉴를 연 뒤에도 타깃 메뉴($targetMenuKeywords)를 찾지 못함 -> 노드 덤프 시작")
                dumpNodeTree(root)
            }
        }

        // 특정 채팅방(예: 카카오톡 "모두의 AI 톡톡박사") 진입 처리 (최대 3회 단계별 재시도)
        if (!targetChatRoomTitle.isNullOrBlank()) {
            val editNodeNow = findEditableNode(root)
            val hasRoomTitle = hasTextNode(root, targetChatRoomTitle)
            Log.e(
                TAG,
                "방 상태 확인 | retry=$roomRetryCount | editNode=${editNodeNow != null} | hasRoomTitle=$hasRoomTitle"
            )

            // 1단계: 이미 목표 채팅방 안이면 그대로 입력/전송 진행
            if (editNodeNow != null && hasRoomTitle) {
                Log.e(TAG, "1단계: 이미 '$targetChatRoomTitle' 채팅방 내부임 -> 바로 입력/전송")
            } else if (roomRetryCount < 3) {
                // 2단계: 다른 채팅방이 열려 있으면 뒤로 가기로 목록 복귀
                if (editNodeNow != null && !hasRoomTitle) {
                    val backed = performGlobalAction(GLOBAL_ACTION_BACK)
                    Log.e(TAG, "2단계: 다른 채팅방 열림 감지 -> 뒤로 가기 수행($backed) | retry=$roomRetryCount")
                    handler.postDelayed({
                        injectTextAndSend(
                            targetPkg = targetPkg,
                            text = text,
                            autoSend = autoSend,
                            targetChatRoomTitle = targetChatRoomTitle,
                            targetMenuKeywords = targetMenuKeywords,
                            roomRetryCount = roomRetryCount + 1,
                            hasAttemptedMenuDrawer = hasAttemptedMenuDrawer,
                            hasAttemptedMenuOpen = hasAttemptedMenuOpen,
                            onResult = onResult
                        )
                    }, 700L)
                    return
                }

                // 3단계-A: 현재 화면에 목표 채팅방 노드가 보이면 클릭해서 진입
                val roomNode = findTextNode(root, targetChatRoomTitle)
                if (roomNode != null) {
                    val rect = Rect()
                    roomNode.getBoundsInScreen(rect)
                    Log.e(
                        TAG,
                        "3단계-A: '$targetChatRoomTitle' 노드 발견 | text=${roomNode.text} | desc=${roomNode.contentDescription} | bounds=$rect"
                    )
                    val clicked = clickNodeByGestureOrParent(roomNode)
                    Log.e(TAG, "목록에서 '$targetChatRoomTitle' 클릭 결과=$clicked | retry=$roomRetryCount")
                    handler.postDelayed({
                        injectTextAndSend(
                            targetPkg = targetPkg,
                            text = text,
                            autoSend = autoSend,
                            targetChatRoomTitle = targetChatRoomTitle,
                            targetMenuKeywords = targetMenuKeywords,
                            roomRetryCount = roomRetryCount + 1,
                            hasAttemptedMenuDrawer = hasAttemptedMenuDrawer,
                            hasAttemptedMenuOpen = hasAttemptedMenuOpen,
                            onResult = onResult
                        )
                    }, 900L)
                    return
                }

                // 3단계-B: 안 보이면 하단 '채팅' 탭을 눌러 채팅 목록으로 전환 후 재탐색
                val chatTabNode = findChatTabNode(root)
                if (chatTabNode != null) {
                    val rect = Rect()
                    chatTabNode.getBoundsInScreen(rect)
                    Log.e(
                        TAG,
                        "3단계-B: '채팅' 탭 후보 발견 | cls=${chatTabNode.className} | id=${chatTabNode.viewIdResourceName} | text=${chatTabNode.text} | desc=${chatTabNode.contentDescription} | click=${chatTabNode.isClickable} | bounds=$rect"
                    )
                    val tabClicked = clickNodeByGestureOrParent(chatTabNode)
                    Log.e(TAG, "하단 '채팅' 탭 전환 클릭 결과=$tabClicked | retry=$roomRetryCount")
                    handler.postDelayed({
                        injectTextAndSend(
                            targetPkg = targetPkg,
                            text = text,
                            autoSend = autoSend,
                            targetChatRoomTitle = targetChatRoomTitle,
                            targetMenuKeywords = targetMenuKeywords,
                            roomRetryCount = roomRetryCount + 1,
                            hasAttemptedMenuDrawer = hasAttemptedMenuDrawer,
                            hasAttemptedMenuOpen = hasAttemptedMenuOpen,
                            onResult = onResult
                        )
                    }, 700L)
                    return
                } else {
                    Log.w(TAG, "3단계-B 실패: '$targetChatRoomTitle'도, '채팅' 탭도 찾지 못함 -> 현재 화면 노드 덤프 시작")
                    dumpNodeTree(root)
                }
            } else {
                Log.w(TAG, "'$targetChatRoomTitle' 진입 재시도 초과(retry=$roomRetryCount) -> 현재 화면 노드 덤프 시작")
                dumpNodeTree(root)
            }
        }

        val editNode = findEditableNode(root)
        if (editNode == null) {
            // 에이닷올 홈처럼 입력란이 Button("에이닷올에게 물어보세요") 뒤에 숨겨진 경우 클릭하여 EditText를 오픈
            val promptBtn = findAnyTextNode(root, ADOT_PROMPT_BUTTON_LABELS)
            if (promptBtn != null) {
                val tapped = clickNodeByGestureOrParent(promptBtn)
                Log.e(TAG, "EditText 미발견 -> '에이닷올에게 물어보세요' 버튼 클릭 결과=$tapped")
                onResult?.invoke(tapped)
                return
            }

            Log.w(TAG, "편집 가능한 입력란(EditText)을 찾지 못함 -> 현재 화면 노드 덤프 시작")
            dumpNodeTree(root)
            onResult?.invoke(false)
            return
        }

        // 1. 입력란 포커스 시도
        editNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)

        // 2. ACTION_SET_TEXT로 직접 텍스트 주입
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val setTextOk = editNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        Log.e(TAG, "ACTION_SET_TEXT 결과=$setTextOk | cls=${editNode.className} | id=${editNode.viewIdResourceName}")

        if (setTextOk) {
            // 중복 입력 방지를 위해 IME 대기 상태 정리
            ModuGoStateManager.pendingPromptText = null
            ModuGoStateManager.pendingCreatedAt = 0L
            ModuGoStateManager.currentState = AgentState.DELEGATED_TO_TARGET_AI

            if (autoSend) {
                handler.postDelayed({
                    val clicked = clickSendButton(targetPkg)
                    onResult?.invoke(clicked)
                }, 500L)
            } else {
                onResult?.invoke(true)
            }
        } else {
            // 3. ACTION_SET_TEXT가 막힌 입력창 -> 좌표 터치로 키보드를 올려 IME 주입으로 폴백
            val rect = Rect()
            editNode.getBoundsInScreen(rect)
            val tapped = if (!rect.isEmpty && rect.width() > 0 && rect.height() > 0) {
                tapByGesture(rect.exactCenterX(), rect.exactCenterY())
            } else {
                editNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            Log.e(TAG, "ACTION_SET_TEXT 실패 -> 입력란 자동 터치 폴백 결과=$tapped | bounds=$rect")
            onResult?.invoke(tapped)
        }
    }

    /**
     * 현재 활성 윈도우에서 전송 버튼 노드를 탐색해 클릭합니다.
     * 유효 좌표가 있으면 [tapByGesture]를 우선 시도하고, 실패 시 [clickNodeOrParent]로 폴백합니다.
     */
    fun clickSendButton(targetPkg: String?): Boolean {
        val root = rootInActiveWindow ?: run {
            Log.e(TAG, "rootInActiveWindow is null")
            return false
        }

        val activePkg = root.packageName?.toString()
        Log.e(TAG, "clickSendButton 호출 | activePkg=$activePkg | targetPkg=$targetPkg")

        if (!targetPkg.isNullOrEmpty() && activePkg != targetPkg) {
            Log.w(TAG, "패키지 불일치: active=$activePkg, target=$targetPkg")
            return false
        }

        val sendNode = findSendNode(root)
        if (sendNode != null) {
            val rect = Rect()
            sendNode.getBoundsInScreen(rect)
            Log.e(
                TAG,
                "후보 노드 발견 | cls=${sendNode.className} | id=${sendNode.viewIdResourceName} | desc=${sendNode.contentDescription} | text=${sendNode.text} | click=${sendNode.isClickable} | en=${sendNode.isEnabled} | bounds=$rect"
            )

            val gestureOk = if (!rect.isEmpty && rect.width() > 0 && rect.height() > 0) {
                tapByGesture(rect.exactCenterX(), rect.exactCenterY())
            } else {
                false
            }

            val actionOk = if (!gestureOk) {
                clickNodeOrParent(sendNode)
            } else {
                false
            }

            Log.e(TAG, "전송 시도 결과 | gestureOk=$gestureOk | actionOk=$actionOk")
            return gestureOk || actionOk
        } else {
            Log.w(TAG, "전송 버튼 노드를 찾지 못함")
            return false
        }
    }

    /**
     * [디버깅 전용] 현재 화면의 뷰 트리를 재귀 순회하며 의미 있는 노드 정보를 Logcat에 출력합니다.
     * (텍스트·설명·ID·편집 가능 중 하나라도 해당하는 노드, 최대 120개)
     */
    private fun dumpNodeTree(root: AccessibilityNodeInfo, maxNodes: Int = 120) {
        var count = 0
        val rect = Rect()

        fun traverse(node: AccessibilityNodeInfo, depth: Int) {
            if (count >= maxNodes) return

            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val id = node.viewIdResourceName?.trim().orEmpty()
            val cls = node.className?.toString()?.substringAfterLast('.').orEmpty()

            if (text.isNotEmpty() || desc.isNotEmpty() || id.isNotEmpty() || node.isEditable) {
                node.getBoundsInScreen(rect)
                Log.e(
                    TAG,
                    "DUMP[$count] d=$depth | $cls | id=$id | text='$text' | desc='$desc' | click=${node.isClickable} | edit=${node.isEditable} | bounds=$rect"
                )
                count++
            }

            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                traverse(child, depth + 1)
            }
        }

        Log.e(TAG, "========== NODE DUMP START ==========")
        traverse(root, 0)
        Log.e(TAG, "=========== NODE DUMP END (${count}개) ===========")
    }

    /** 특정 문자열을 포함한 노드가 현재 화면에 존재하는지 확인합니다. */
    private fun hasTextNode(root: AccessibilityNodeInfo, targetText: String): Boolean {
        return findTextNode(root, targetText) != null
    }

    /** 여러 키워드 중 하나라도 포함하는 첫 번째 노드를 반환합니다. */
    private fun findAnyTextNode(node: AccessibilityNodeInfo, keywords: List<String>): AccessibilityNodeInfo? {
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()

        val matched = keywords.any { kw ->
            text.contains(kw, ignoreCase = true) || desc.contains(kw, ignoreCase = true)
        }
        if (matched && node.isEnabled) {
            return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findAnyTextNode(child, keywords)
            if (found != null) return found
        }
        return null
    }

    /** 뷰 트리를 재귀 탐색하여 [targetText]를 포함하는 첫 번째 노드를 반환합니다. */
    private fun findTextNode(node: AccessibilityNodeInfo, targetText: String): AccessibilityNodeInfo? {
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()

        if (text.contains(targetText, ignoreCase = true) || desc.contains(targetText, ignoreCase = true)) {
            return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findTextNode(child, targetText)
            if (found != null) return found
        }
        return null
    }

    /**
     * 카카오톡 하단 내비게이션의 '채팅' 탭 노드를 탐색합니다.
     * (`"채팅"`, `"채팅 탭"`, `"채팅, 2개 중..."` 등 변형 라벨을 잡기 위해 `contains`도 허용)
     */
    private fun findChatTabNode(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()

        val isChatTab = KAKAO_CHAT_TAB_LABELS.any { label ->
            text.equals(label, ignoreCase = true) ||
                    desc.equals(label, ignoreCase = true) ||
                    desc.contains(label, ignoreCase = true)
        }
        if (isChatTab && node.isEnabled) {
            return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findChatTabNode(child)
            if (found != null) return found
        }
        return null
    }

    /** 노드의 부모 클릭 액션을 우선 시도하고, 실패 시 좌표 제스처로 탭합니다. */
    private fun clickNodeByGestureOrParent(node: AccessibilityNodeInfo): Boolean {
        val parentClickOk = clickNodeOrParent(node)
        Log.e(TAG, "clickNodeByGestureOrParent: parentClickOk=$parentClickOk")
        if (parentClickOk) return true
        val rect = Rect()
        node.getBoundsInScreen(rect)
        return if (!rect.isEmpty && rect.width() > 0 && rect.height() > 0) {
            tapByGesture(rect.exactCenterX(), rect.exactCenterY())
        } else {
            false
        }
    }

    /** 뷰 트리를 재귀 탐색하여 활성화된 첫 번째 편집 가능 노드(`EditText` 등)를 반환합니다. */
    private fun findEditableNode(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val cls = node.className?.toString().orEmpty()
        if ((node.isEditable || cls.contains("EditText", ignoreCase = true)) && node.isEnabled) {
            return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findEditableNode(child)
            if (found != null) return found
        }
        return null
    }

    /** 화면 좌표 `(x, y)`에 60ms 길이의 단일 탭 제스처를 발송합니다. */
    private fun tapByGesture(x: Float, y: Float): Boolean {
        val path = Path().apply {
            moveTo(x, y)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val dispatched = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    Log.e(TAG, "dispatchGesture 완료 -> ($x, $y)")
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    Log.e(TAG, "dispatchGesture 취소됨 -> ($x, $y)")
                }
            },
            null
        )
        Log.e(TAG, "dispatchGesture 요청 결과=$dispatched -> ($x, $y)")
        return dispatched
    }

    /** 노드 자체가 클릭 불가능할 때 최대 4단계 상위 부모까지 올라가며 `ACTION_CLICK`을 수행합니다. */
    private fun clickNodeOrParent(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < 4) {
            if (current.isClickable && current.isEnabled) {
                return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            current = current.parent
            depth++
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    /**
     * `contentDescription`, `text`, `viewIdResourceName`을 기준으로
     * 활성화된 전송 버튼 노드를 재귀 탐색합니다.
     */
    private fun findSendNode(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val text = node.text?.toString()?.trim().orEmpty()
        val viewId = node.viewIdResourceName?.trim().orEmpty()

        val isSendLabel = SEND_LABELS.any { label ->
            desc.equals(label, ignoreCase = true) ||
                    desc.contains(label, ignoreCase = true) ||
                    text.equals(label, ignoreCase = true)
        } || viewId.contains("send", ignoreCase = true)

        if (isSendLabel && node.isEnabled) {
            return node
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findSendNode(child)
            if (found != null) return found
        }
        return null
    }
}