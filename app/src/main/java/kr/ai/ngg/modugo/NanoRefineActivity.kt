/**
 * 모두고 (ModuGo) - Foreground Bridge Activity for Gemini Nano Inference
 *
 * ML Kit GenAI Prompt API(Gemini Nano)가 백그라운드 서비스가 아닌 포그라운드 컨텍스트에서만
 * 안정적으로 추론되는 제약에 대응하기 위한 투명 브릿지 액티비티입니다.
 *
 * [동작 흐름]
 * 1. [VoiceWakeOverlayService]로부터 [EXTRA_RAW_SPEECH]를 전달받아 투명 테마 위에 실행됩니다.
 * 2. [GeminiNanoRefiner.refineSpeechOrNull]을 호출하고, 실패/미지원 시 [IntentRouter] 기본 규칙 정제로 폴백합니다.
 * 3. 결과를 [ModuGoStateManager.onNanoRefineCompleted] 콜백으로 돌려주고 즉시 `finish()`합니다.
 *    (만약 서비스가 종료되어 콜백이 없는 예외 상황이면 직접 라우팅을 수행합니다.)
 */
package kr.ai.ngg.modugo

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class NanoRefineActivity : Activity() {

    companion object {
        /** STT 원본 발화 문자열을 전달받는 인텐트 엑스트라 키 */
        const val EXTRA_RAW_SPEECH = "extra_raw_speech"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val rawSpeech = intent.getStringExtra(EXTRA_RAW_SPEECH)
        if (rawSpeech.isNullOrBlank()) {
            finish()
            return
        }

        // 아주 가벼운 반투명 포그라운드 안내 (투명 테마 위에 최소 표시하여 시야 방해 최소화)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#88000000"))
            setPadding(60, 40, 60, 40)
            addView(TextView(context).apply {
                text = "✨ AI가 문장을 정리하고 있습니다..."
                textSize = 20f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
            })
        }
        setContentView(layout)

        CoroutineScope(Dispatchers.Main).launch {
            val nanoCleaned = GeminiNanoRefiner.refineSpeechOrNull(rawSpeech)
            val usedNano = !nanoCleaned.isNullOrBlank()
            val baseResult = IntentRouter.refineAndClassify(rawSpeech)
            val finalText = if (usedNano) nanoCleaned!! else baseResult.refinedText

            Log.d(
                "ModuGoRefine",
                "raw='$rawSpeech' | usedNano=$usedNano | final='$finalText'"
            )

            val callback = ModuGoStateManager.onNanoRefineCompleted
            if (callback != null) {
                // Service가 살아 있으면 결과만 돌려주고, 안내 멘트 + 라우팅은 Service가 담당
                callback.invoke(rawSpeech, finalText, usedNano)
            } else {
                // 예외 상황(Service 미실행 등)일 때만 액티비티가 직접 라우팅 수행
                IntentRouter.executeRoute(
                    this@NanoRefineActivity,
                    baseResult.copy(refinedText = finalText)
                )
            }
            finish()
        }
    }
}