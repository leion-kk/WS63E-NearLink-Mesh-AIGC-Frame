package com.meshgateway

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.concurrent.TimeUnit

enum class AiGenerateMode { PAINT, EMOTION, WALLPAPER }

class DashScopeClient {
    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    suspend fun generateBitmap(
        mode: AiGenerateMode,
        prompt: String,
        style: String,
        city: String = "深圳",
        onStatus: (String) -> Unit = {},
    ): Bitmap = withContext(Dispatchers.IO) {
        val imagePrompt = when (mode) {
            AiGenerateMode.PAINT -> buildPaintPrompt(prompt, onStatus)
            AiGenerateMode.EMOTION -> buildEmotionPrompt(prompt, onStatus)
            AiGenerateMode.WALLPAPER -> buildWallpaperPrompt(city, onStatus)
        }
        onStatus("提交图片生成任务…")
        val imageUrl = generateImage(imagePrompt, style, onStatus)
        onStatus("下载生成图片…")
        downloadBitmap(imageUrl)
    }

    private fun buildPaintPrompt(userPrompt: String, onStatus: (String) -> Unit): String {
        onStatus("优化提示词…")
        val optimizePrompt = """
            用户想要生成一张图片，请把以下描述优化为高质量的英文图片生成提示词。
            要求：
            1. 保留用户的核心意图
            2. 添加构图、光影、细节描述
            3. 适合横屏 16:9 比例
            4. 只输出优化后的英文提示词，不要输出其他内容

            用户描述：$userPrompt
        """.trimIndent()
        return runCatching { callLlm(optimizePrompt) }.getOrElse { userPrompt }
    }

    private fun buildEmotionPrompt(userText: String, onStatus: (String) -> Unit): String {
        onStatus("分析情绪…")
        val emotionPrompt = """
            请分析以下用户输入的情绪，并生成治愈系图片提示词。

            用户输入：$userText

            严格按以下 JSON 格式返回，不要输出其他内容：
            {
              "image_prompt": "对应的英文图片生成提示词，要求：治愈系、温暖、有安全感、横屏构图"
            }
        """.trimIndent()
        return runCatching {
            val raw = callLlm(emotionPrompt)
            JSONObject(cleanJson(raw)).optString("image_prompt")
                .ifBlank { "a peaceful healing scene, warm light, gentle colors" }
        }.getOrElse { "a peaceful starry night with warm glowing stars, healing watercolor style" }
    }

    private fun buildWallpaperPrompt(city: String, onStatus: (String) -> Unit): String {
        onStatus("生成环境描述…")
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val timeSlot = when (hour) {
            in 6..8 -> "清晨"
            in 9..11 -> "上午"
            in 12..13 -> "正午"
            in 14..16 -> "下午"
            in 17..18 -> "傍晚"
            in 19..21 -> "夜晚"
            else -> "深夜"
        }
        val wallpaperPrompt = """
            请根据以下环境信息，生成一张壁纸的英文提示词。

            当前时间段：$timeSlot
            城市：$city

            要求：
            1. 画面要有氛围感，匹配时间段
            2. 适合横屏 16:9 比例
            3. 风格偏治愈、诗意、有中国美学元素

            严格按以下 JSON 格式返回：
            {
              "image_prompt": "英文图片生成提示词"
            }
        """.trimIndent()
        return runCatching {
            val raw = callLlm(wallpaperPrompt)
            JSONObject(cleanJson(raw)).optString("image_prompt")
                .ifBlank { "a serene $timeSlot scene in $city, beautiful atmosphere, watercolor style" }
        }.getOrElse { "a serene $timeSlot scene, beautiful atmosphere, watercolor style" }
    }

    private fun callLlm(prompt: String, systemPrompt: String = ""): String {
        val messages = JSONArray()
        if (systemPrompt.isNotBlank()) {
            messages.put(JSONObject().put("role", "system").put("content", systemPrompt))
        }
        messages.put(JSONObject().put("role", "user").put("content", prompt))

        val body = JSONObject()
            .put("model", AiConfig.LLM_MODEL)
            .put("input", JSONObject().put("messages", messages))
            .put("parameters", JSONObject().put("result_format", "message"))
            .toString()

        val req = Request.Builder()
            .url(AiConfig.LLM_API_URL)
            .addHeader("Authorization", "Bearer ${AiConfig.DASHSCOPE_API_KEY}")
            .addHeader("Content-Type", "application/json")
            .post(body.toRequestBody(jsonType))
            .build()

        http.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw RuntimeException("LLM 请求失败 (${resp.code}): ${text.take(200)}")
            var content = JSONObject(text)
                .getJSONObject("output")
                .getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
                .trim()
            if (content.startsWith("```")) {
                content = content.substringAfter('\n').substringBeforeLast("```").trim()
            }
            return content
        }
    }

    private fun generateImage(prompt: String, style: String, onStatus: (String) -> Unit): String {
        val input = JSONObject().put("prompt", prompt)
        val params = JSONObject()
            .put("style", style)
            .put("size", AiConfig.DEFAULT_IMAGE_SIZE)
            .put("n", 1)
        val body = JSONObject()
            .put("model", AiConfig.IMAGE_MODEL)
            .put("input", input)
            .put("parameters", params)
            .toString()

        val createReq = Request.Builder()
            .url(AiConfig.IMAGE_API_URL)
            .addHeader("Authorization", "Bearer ${AiConfig.DASHSCOPE_API_KEY}")
            .addHeader("Content-Type", "application/json")
            .addHeader("X-DashScope-Async", "enable")
            .post(body.toRequestBody(jsonType))
            .build()

        val taskId = http.newCall(createReq).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw RuntimeException("图片任务创建失败 (${resp.code}): ${text.take(200)}")
            val output = JSONObject(text).optJSONObject("output")
                ?: throw RuntimeException("未获取到 task_id: ${text.take(200)}")
            output.optString("task_id").ifBlank {
                throw RuntimeException("未获取到 task_id: ${text.take(200)}")
            }
        }

        onStatus("AI 生成中，通常需要 30 秒到 3 分钟…")
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < AiConfig.GENERATE_TIMEOUT_MS) {
            val queryReq = Request.Builder()
                .url(AiConfig.TASK_QUERY_URL.format(taskId))
                .addHeader("Authorization", "Bearer ${AiConfig.DASHSCOPE_API_KEY}")
                .get()
                .build()

            val taskResult = http.newCall(queryReq).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw RuntimeException("查询任务失败 (${resp.code})")
                JSONObject(text).getJSONObject("output")
            }

            when (taskResult.optString("task_status")) {
                "SUCCEEDED" -> {
                    val results = taskResult.getJSONArray("results")
                    return results.getJSONObject(0).getString("url")
                }
                "FAILED" -> {
                    val code = taskResult.optString("code")
                    val msg = taskResult.optString("message")
                    throw RuntimeException("图片生成失败: $code $msg")
                }
                else -> {
                    val elapsed = ((System.currentTimeMillis() - start) / 1000).toInt()
                    onStatus("AI 生成中… (${elapsed}s)")
                }
            }
            Thread.sleep(AiConfig.POLL_INTERVAL_MS)
        }
        throw RuntimeException("图片生成超时，请稍后重试")
    }

    private fun downloadBitmap(url: String): Bitmap {
        val req = Request.Builder().url(url).get().build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw RuntimeException("下载图片失败 (${resp.code})")
            val bytes = resp.body?.bytes() ?: throw RuntimeException("图片内容为空")
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?: throw RuntimeException("图片解码失败")
        }
    }

    private fun cleanJson(raw: String): String {
        var text = raw.trim()
        if (text.startsWith("```")) {
            text = text.substringAfter('\n').substringBeforeLast("```").trim()
        }
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        return if (start >= 0 && end > start) text.substring(start, end + 1) else text
    }
}
