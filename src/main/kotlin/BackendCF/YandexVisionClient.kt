package com.example.BackendCF

import io.ktor.client.*
import io.ktor.client.engine.cio.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.application.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.util.Base64

val yandexClient = HttpClient(CIO) {
    install(ContentNegotiation) {
        json(Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        })
    }
}

@Serializable
data class OpenAIRequest(
    val model: String,
    val messages: List<OpenAIMessage>,
    val temperature: Double = 0.7
)

@Serializable
data class OpenAIMessage(
    val role: String,
    val content: JsonElement
)

@Serializable
data class OpenAIResponse(
    val choices: List<Choice>? = null,
    val error: OpenAIError? = null
)

@Serializable
data class OpenAIError(val message: String? = null, val type: String? = null)

@Serializable
data class Choice(val message: ChoiceMessage? = null)

@Serializable
data class ChoiceMessage(val content: String? = null)

suspend fun Application.analyzeWithYandexVision(bytes: ByteArray): String {
    val folderId = environment.config.property("yandex.folderId").getString()
    val apiKey = environment.config.property("yandex.apiKey").getString()

    // ПРАВИЛЬНАЯ мультимодальная модель от Яндекса (Qwen Vision)
    val modelName = "qwen3.6-35b-a3b"
    val modelUri = "gpt://${folderId}/${modelName}"

    val base64Image = Base64.getEncoder().encodeToString(bytes)

    // 1. Системное сообщение (обычная строка)
    val systemMessage = OpenAIMessage(
        role = "system",
        content = JsonPrimitive("Ты — эксперт-диетолог и фуд-фотограф. Определи, что за блюдо на фото. Оцени его примерный вес в граммах на основе объема порции. Ответь одним предложением в формате: 'Название блюда, вес ХХХ грамм'.")
    )

    // 2. Пользовательское сообщение (массив из текста и картинки в Base64)
    val userContent = buildJsonArray {
        addJsonObject {
            put("type", "text")
            put("text", "Что за блюдо на фото и какой вес?")
        }
        addJsonObject {
            put("type", "image_url")
            putJsonObject("image_url") {
                put("url", "data:image/jpeg;base64,$base64Image")
            }
        }
    }
    val userMessage = OpenAIMessage(role = "user", content = userContent)

    val request = OpenAIRequest(
        model = modelUri,
        messages = listOf(systemMessage, userMessage)
    )

    return try {
        val response = yandexClient.post("https://ai.api.cloud.yandex.net/v1/chat/completions") {
            header(HttpHeaders.Authorization, "Api-Key $apiKey")
            header("OpenAI-Project", folderId)
            contentType(ContentType.Application.Json)
            setBody(request)
        }

        val rawText = response.bodyAsText()
        println("🔴 СЫРОЙ ОТВЕТ ЯНДЕКСА: $rawText")

        val jsonParser = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }

        val yandexResponse = jsonParser.decodeFromString<OpenAIResponse>(rawText)

        if (yandexResponse.error != null) {
            println("❌ ОШИБКА API: ${yandexResponse.error.message}")
            return "Ошибка API: ${yandexResponse.error.message}"
        }

        val rawRecognizedText = yandexResponse.choices?.firstOrNull()?.message?.content ?: "Не удалось распознать"

        val thinkStart = "<" + "think" + ">"
        val thinkEnd = "<" + "/think" + ">"
        val blockRegexPattern = thinkStart + ".*?" + thinkEnd

        val cleanText = rawRecognizedText
            .replace("\\u003c", "<")
            .replace("\\u003e", ">")
            .replace(Regex(blockRegexPattern, RegexOption.DOT_MATCHES_ALL), "")
            .split("\n")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .lastOrNull() ?: ""

        println("✅ УСПЕШНО РАСПОЗНАНО (ЧИСТЫЙ ТЕКСТ): $cleanText")

        cleanText

    } catch (e: Exception) {
        println("💥 КРИТИЧЕСКАЯ ОШИБКА: ${e.message}")
        e.printStackTrace()
        "Ошибка сети"
    }
}