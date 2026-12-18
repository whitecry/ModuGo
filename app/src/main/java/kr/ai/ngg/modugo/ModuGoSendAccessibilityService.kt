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
     * 1차: `ACTION_SET_TEXT`로 직접 주입 (성공 시 대기 상태 정리 후 500ms 뒤 전송 버튼 클릭)
     * 2차 폴백: `ACTION_SET_TEXT`가 막힌 입력창은 좌표 제스처로 입력란을 터치해
     *          [ModuGoImeService.onStartInputView]가 이어서 주입하도록 유도합니다.
     */
    fun injectTextAndSend(
        targetPkg: String?,
        text: String,
        autoSend: Boolean = true,
        onResult: ((Boolean) -> Unit)? = null
    ) {
        val root = rootInActiveWindow ?: run {
            Log.e(TAG, "injectTextAndSend: rootInActiveWindow is null")
            onResult?.invoke(false)
            return
        }

        val activePkg = root.packageName?.toString()
        if (!targetPkg.isNullOrEmpty() && activePkg != targetPkg) {
            Log.w(TAG, "injectTextAndSend 패키지 불일치: active=$activePkg, target=$targetPkg")
            onResult?.invoke(false)
            return
        }

        val editNode = findEditableNode(root)
        if (editNode == null) {
            Log.w(TAG, "편집 가능한 입력란(EditText)을 찾지 못함")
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