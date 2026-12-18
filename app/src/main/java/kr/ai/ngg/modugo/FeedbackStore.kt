/**
 * 모두고 (ModuGo) - Local User Feedback Queue & Batch Reporter
 *
 * 플로팅 배지(/)로 수집된 사용자 피드백을 로컬 SharedPreferences에 저장하고,
 * 일괄 전송 시 Markdown 리포트를 생성하여 중계 서버(POST) 또는 GitHub Issue로 보냅니다.
 * 외부 DB 없이 동작하며, 개선 요청(👎)은 최근 50건까지만 유지합니다.
 */
package kr.ai.ngg.modugo

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

object FeedbackStore {
    private const val PREF_NAME = "modugo_feedback"
    private const val KEY_POSITIVE_COUNT = "positive_count"
    private const val KEY_NEGATIVE_LIST = "negative_list"

    /** 긍정(👍) 피드백 카운트를 1 증가시킵니다. */
    fun recordPositive(context: Context) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val current = prefs.getInt(KEY_POSITIVE_COUNT, 0)
        prefs.edit().putInt(KEY_POSITIVE_COUNT, current + 1).apply()
    }

    /**
     * 부정(👎) 피드백을 로컬 JSON 큐에 추가합니다. (최대 최근 50건 유지)
     *
     * @param operator 당시 라우팅된 운영사 코드
     * @param promptText 정제된 입력 프롬프트
     * @param voiceComment 사용자가 음성으로 남긴 불편 사항 (없으면 빈 문자열)
     */
    fun recordNegative(
        context: Context,
        operator: String,
        promptText: String,
        voiceComment: String = ""
    ) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val arr = try {
            JSONArray(prefs.getString(KEY_NEGATIVE_LIST, "[]"))
        } catch (_: Exception) {
            JSONArray()
        }

        val item = JSONObject().apply {
            put("ts", System.currentTimeMillis())
            put("operator", operator)
            put("prompt", promptText)
            put("comment", voiceComment)
        }
        arr.put(item)

        // 저장소 비대화 방지를 위한 슬라이딩 트리밍(최근 50건 유지)
        val trimmed = JSONArray()
        val start = maxOf(0, arr.length() - 50)
        for (i in start until arr.length()) {
            trimmed.put(arr.get(i))
        }
        prefs.edit().putString(KEY_NEGATIVE_LIST, trimmed.toString()).apply()
    }

    /** 누적된 긍정(👍) 피드백 건수를 반환합니다. */
    fun getPositiveCount(context: Context): Int {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_POSITIVE_COUNT, 0)
    }

    /** 누적된 부정(👎) 피드백 건수를 반환합니다. */
    fun getNegativeCount(context: Context): Int {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return try {
            JSONArray(prefs.getString(KEY_NEGATIVE_LIST, "[]")).length()
        } catch (_: Exception) {
            0
        }
    }

    /**
     * 누적된 피드백을 GitHub Issue 본문에 적합한 Markdown 문자열로 생성합니다.
     */
    fun buildBatchReport(context: Context): String {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val posCount = prefs.getInt(KEY_POSITIVE_COUNT, 0)
        val arr = try {
            JSONArray(prefs.getString(KEY_NEGATIVE_LIST, "[]"))
        } catch (_: Exception) {
            JSONArray()
        }

        val sb = StringBuilder()
        sb.appendLine("### 모두고 사용자 피드백 요약")
        sb.appendLine("- **👍 칭찬 누적:** ${posCount}건")
        sb.appendLine("- **👎 개선 요청:** ${arr.length()}건")
        sb.appendLine()
        sb.appendLine("### 상세 내역")

        for (i in 0 until arr.length()) {
            val item = arr.getJSONObject(i)
            val op = item.optString("operator")
            val prompt = item.optString("prompt")
            val comment = item.optString("comment").ifBlank { "(음성 의견 없음)" }
            sb.appendLine("${i + 1}. **[$op]** 입력: `$prompt` / 의견: $comment")
        }
        return sb.toString().trim()
    }

    /** 전송 완료 후 로컬 피드백 카운트 및 큐를 초기화합니다. */
    fun clearAll(context: Context) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_POSITIVE_COUNT, 0)
            .putString(KEY_NEGATIVE_LIST, "[]")
            .apply()
    }

    /**
     * [전송 방식 A] 사용자 승인 후 중계 서버(Cloudflare Workers 등)로 JSON POST 전송합니다.
     * 성공(HTTP 2xx) 시 로컬 큐를 자동 초기화하며, 결과 콜백은 메인 스레드에서 호출됩니다.
     *
     * @param workerUrl 중계 서버 엔드포인트 URL
     * @param onResult 전송 성공 여부 콜백
     */
    fun submitBatchToWorker(
        context: Context,
        workerUrl: String,
        onResult: (Boolean) -> Unit
    ) {
        val posCount = getPositiveCount(context)
        val negCount = getNegativeCount(context)
        val reportBody = buildBatchReport(context)
        val title = "[일괄 피드백] 👍 ${posCount}건 / 👎 ${negCount}건"

        Thread {
            val ok = try {
                val payload = JSONObject().apply {
                    put("title", title)
                    put("body", reportBody)
                    put("positiveCount", posCount)
                    put("negativeCount", negCount)
                }
                val conn = (URL(workerUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    connectTimeout = 7000
                    readTimeout = 7000
                    doOutput = true
                }
                conn.outputStream.use { os ->
                    os.write(payload.toString().toByteArray(StandardCharsets.UTF_8))
                }
                val code = conn.responseCode
                conn.disconnect()
                code in 200..299
            } catch (_: Exception) {
                false
            }

            if (ok) {
                clearAll(context)
            }
            Handler(Looper.getMainLooper()).post { onResult(ok) }
        }.start()
    }

    /**
     * [전송 방식 B] 중계 서버 없이 GitHub Issue 작성 화면을 제목·본문 프리필(prefill)로 엽니다.
     * (GitHub 계정이 있는 사용자·기여자용)
     */
    fun openBatchGitHubIssue(
        context: Context,
        repoOwner: String,
        repoName: String
    ) {
        val posCount = getPositiveCount(context)
        val negCount = getNegativeCount(context)
        val title = URLEncoder.encode("[일괄 피드백] 👍 ${posCount}건 / 👎 ${negCount}건", StandardCharsets.UTF_8.name())
        val body = URLEncoder.encode(buildBatchReport(context), StandardCharsets.UTF_8.name())

        val url = "https://github.com/$repoOwner/$repoName/issues/new?title=$title&body=$body"
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}