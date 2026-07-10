package com.example.BackendCF // ⚠️ ОБЯЗАТЕЛЬНО маленькими буквами!

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.DefaultRequest
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.HttpHeaders
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

val deepSeekClient = HttpClient(CIO){
    install(ContentNegotiation) {
        json(
            Json {
                ignoreUnknownKeys = true
            }
        )
    }
    install(DefaultRequest){
        header(HttpHeaders.ContentType, "application/json")
        header(HttpHeaders.Authorization, "Bearer sk-937ab52a9f8745719b03327b57fe6b50")
    }
}

suspend fun askNeural(prompt:String):String{
    val messages = listOf(DeepSeekMessage("user",prompt))
    val request = DeepSeekRequest("deepseek-chat",messages,0.3)

    val response = deepSeekClient.post("https://api.deepseek.com/chat/completions"){
        setBody(request)
    }
    val chatResponse: DeepSeekResponse = response.body()
    return chatResponse.choices?.firstOrNull()?.message?.content ?: "Нет ответа"
}

@Serializable
data class DeepSeekRequest(val model: String, val messages: List<DeepSeekMessage>, val temperature: Double)

@Serializable
data class DeepSeekMessage(val role:String, val content:String)

@Serializable
data class DeepSeekChoice(val message: DeepSeekMessage) // Было Choice

@Serializable
data class DeepSeekResponse(val choices: List<DeepSeekChoice>? = null) // Было ChatResponse