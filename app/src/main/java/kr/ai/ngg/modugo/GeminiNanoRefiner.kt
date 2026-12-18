/**
 * 모두고 (ModuGo) - On-Device LLM (Gemini Nano) Speech Refiner
 *
 * [주의] 파일명은 `GeminiNanoReginer.kt`이나, 실제 선언된 싱글톤 객체명은 `GeminiNanoRefiner`입니다.
 * ML Kit GenAI Prompt API를 래핑하여 STT 원본 텍스트의 추임새 제거 및 문장 정제를 수행합니다.
 * 미지원 기기 또는 오류 발생 시 안전하게 `null`을 반환해 기본 규칙 정제([IntentRouter])로 폴백합니다.
 */
package kr.ai.ngg.modugo

import android.annotation.SuppressLint
import android.util.Log
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest

object GeminiNanoRefiner {

    private const val TAG = "ModuGoNano"
    private var model: GenerativeModel? = null

    /** Debug 빌드에서만 로그를 출력하기 위한 헬퍼 (Release 최적화 이중 보호) */
    private fun logDebug(msg: String) {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, msg)
        }
    }

    /** 싱글톤 [GenerativeModel] 클라이언트 지연 초기화 */
    private fun getModel(): GenerativeModel {
        return model ?: Generation.getClient().also { model = it }
    }

    /**
     * 현재 기기의 Gemini Nano 지원 및 다운로드 상태를 조회합니다.
     *
     * @return [FeatureStatus] 상수 (`AVAILABLE`, `DOWNLOADABLE`, `DOWNLOADING`, `UNAVAILABLE` 등)
     */
    suspend fun checkDetailedStatus(): Int {
        return try {
            val status = getModel().checkStatus()
            logDebug("Gemini Nano status = $status")
            status
        } catch (e: Exception) {
            logDebug("checkStatus error: ${e.javaClass.simpleName}")
            FeatureStatus.UNAVAILABLE
        }
    }

    /**
     * 필요 시 Gemini Nano 모델을 다운로드하고 진행률을 콜백으로 전달합니다.
     *
     * @param onProgress UI 표시용 상태/진행률 메시지 콜백
     * @param onComplete 완료 여부 콜백 (`true`: 사용 준비 완료, `false`: 미지원/실패로 규칙 정제 사용)
     */
    @SuppressLint("DefaultLocale")
    suspend fun downloadIfNeeded(
        onProgress: (String) -> Unit,
        onComplete: (Boolean) -> Unit
    ) {
        try {
            val status = checkDetailedStatus()
            when (status) {
                FeatureStatus.AVAILABLE -> {
                    onProgress("✨ AI 문장 정리(Gemini Nano) 준비 완료")
                    onComplete(true)
                }
                FeatureStatus.DOWNLOADABLE, FeatureStatus.DOWNLOADING -> {
                    onProgress("⏳ AI 문장 정리(Gemini Nano) 다운로드 준비 중...")
                    var totalBytes = 0L

                    getModel().download().collect { downloadStatus ->
                        when (downloadStatus) {
                            is DownloadStatus.DownloadStarted -> {
                                totalBytes = downloadStatus.bytesToDownload
                                val totalMb = totalBytes / (1024.0 * 1024.0)
                                onProgress(
                                    String.format("⏳ 다운로드 시작 (총 %.1f MB)", totalMb)
                                )
                            }
                            is DownloadStatus.DownloadProgress -> {
                                val downloadedBytes = downloadStatus.totalBytesDownloaded
                                val downloadedMb = downloadedBytes / (1024.0 * 1024.0)
                                if (totalBytes > 0L) {
                                    val totalMb = totalBytes / (1024.0 * 1024.0)
                                    val percent = ((downloadedBytes * 100.0) / totalBytes).toInt()
                                        .coerceIn(0, 100)
                                    onProgress(
                                        String.format(
                                            "⏳ AI 모델 다운로드 중... %d%% (%.1f / %.1f MB)",
                                            percent, downloadedMb, totalMb
                                        )
                                    )
                                } else {
                                    onProgress(
                                        String.format("⏳ AI 모델 다운로드 중... (%.1f MB)", downloadedMb)
                                    )
                                }
                            }
                            is DownloadStatus.DownloadCompleted -> {
                                onProgress("✨ AI 문장 정리(Gemini Nano) 준비 완료 (100%)")
                                onComplete(true)
                            }
                            is DownloadStatus.DownloadFailed -> {
                                logDebug("download failed: ${downloadStatus.e?.javaClass?.simpleName}")
                                onProgress("⚙️ 다운로드 실패 (기본 규칙 정제 사용)")
                                onComplete(false)
                            }
                        }
                    }
                }
                else -> {
                    onProgress("⚙️ 이 기기는 기본 규칙 정제를 사용합니다 (UNAVAILABLE)")
                    onComplete(false)
                }
            }
        } catch (e: Exception) {
            logDebug("downloadIfNeeded error: ${e.javaClass.simpleName}")
            onProgress("⚙️ 기본 규칙 정제 사용 (오류)")
            onComplete(false)
        }
    }

    /** 모델이 즉시 추론 가능한 상태인지 간편 확인 */
    suspend fun isAvailable(): Boolean {
        return checkDetailedStatus() == FeatureStatus.AVAILABLE
    }

    /**
     * Gemini Nano를 호출하여 STT 원문을 한 줄의 자연스러운 요청 문장으로 정제합니다.
     *
     * 추론 후 [IntentRouter.normalizeCertificateTerms]를 한 번 더 통과시켜
     * 공공 증명서 용어 정규화를 이중으로 보장합니다.
     *
     * @param rawSpeech STT 원본 발화
     * @return 정제된 문자열. 모델 미지원·오류·빈 응답 시 `null` 반환
     */
    suspend fun refineSpeechOrNull(rawSpeech: String): String? {
        return try {
            val status = checkDetailedStatus()
            if (status != FeatureStatus.AVAILABLE) {
                logDebug("Nano not available yet. status=$status")
                return null
            }

            val prompt = """
                규칙:
                - 추임새(어, 음, 그, 저기 등)를 제거하고 자연스러운 요청 문장 한 줄만 출력하세요.
                - 주민등록등본, 초본, 가족관계증명서 등 공공 증명서 관련 요청에서 '출력', '인쇄', '뽑아'라는 표현이 있으면 반드시 '발급'으로 바꾸세요.
                  예) "주민등록등본 출력해줘" -> "주민등록등본 발급해줘"
                
                원문: "$rawSpeech"
            """.trimIndent()

            // 일관되고 짧은 정제 결과를 얻기 위해 낮은 temperature(0.2)와 토큰 제한(128) 적용
            val request = generateContentRequest(TextPart(prompt)) {
                temperature = 0.2f
                maxOutputTokens = 128
            }

            val response = getModel().generateContent(request)
            val cleaned = response.candidates
                .firstOrNull()
                ?.text
                ?.trim()
                ?.replace(Regex("^\"|\"$"), "")

            if (cleaned.isNullOrBlank()) {
                null
            } else {
                val finalResult = IntentRouter.normalizeCertificateTerms(cleaned)
                logDebug("Nano success (len=${finalResult.length})")
                finalResult
            }
        } catch (e: Exception) {
            logDebug("Nano generateContent failed: ${e.javaClass.simpleName}")
            null
        }
    }

    /** 모델 리소스 해제 (메모리 회수가 필요할 때 호출) */
    fun release() {
        try {
            model?.close()
        } catch (_: Exception) {
        }
        model = null
    }
}