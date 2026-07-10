package com.example.BackendCF

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.PartData
import io.ktor.http.content.forEachPart
import io.ktor.http.content.streamProvider
import io.ktor.server.application.*
import io.ktor.server.request.receiveMultipart
import io.ktor.server.request.receiveNullable
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@OptIn(ExperimentalUnsignedTypes::class)
fun Application.configureRouting() {
    routing {
        post("/request") {
            val request = call.receiveNullable<RequestDish>() ?: return@post call.respond(HttpStatusCode.BadRequest)
            val deepSeekPrompt = """
                Вот входные данные:Название:${request.name} и вес ${request.weight}.
                Твоя задача:
                1. Выделить чистое название блюда.
                2. Выделить числовой вес (в граммах).
                3. Рассчитать калорийность этой порции, опираясь на таблицы калорийности.
                
                Ответь СТРОГО в формате валидного JSON без markdown (```json) и пояснений: 
                {
                  "name": "Название блюда",
                  "weight": 123.4,
                  "calories": 567.8
                }
            """.trimIndent()
            val response = askNeural(deepSeekPrompt)
            call.respondText(response)

        }

        post("/recommendation") {
            val request = call.receiveNullable<User>() ?: return@post call.respond(
                HttpStatusCode.BadRequest, "Неверный формат User"
            )

            val deepSeekPrompt = """
        Ты — профессиональный диетолог и нутрициолог.
        Вот данные твоего клиента:
        Имя: ${request.name}
        Пол: ${request.gender}
        Рост: ${request.height} см
        Вес: ${request.weight} кг
        Цель (режим): ${request.mode}
        Аллергии и ограничения: ${request.allergens} (если пусто или "нет", значит аллергий нет).

        Твоя задача:
        1. Рассчитай суточную норму калорий и БЖУ для этого клиента исходя из его цели.
        2. Подбери 5 КОНКРЕТНЫХ блюд на день (например: "Овсянка с ягодами", "Куриная грудка с гречкой и салатом", "Творог с орехами"), которые в сумме закроют его суточную норму.
        3. СТРОГО ИСКЛЮЧИ любые ингредиенты из списка аллергий.
        4. Для каждого блюда укажи точные примерные КБЖУ (калории, белки, жиры, углеводы) и клетчатку в граммах, а также краткое описание пользы или рецепта.

        Ответь СТРОГО в формате валидного JSON без markdown (без ```json) и без лишних пояснений.
        Структура JSON:
        {
          "rec1": {
            "name": "Название блюда",
            "calories": 350.5,
            "proteins": 25.0,
            "fats": 12.0,
            "carbs": 40.0,
            "fiber": 5.5,
            "description": "Краткое описание блюда"
          },
          "rec2": { ... },
          "rec3": { ... },
          "rec4": { ... },
          "rec5": { ... }
        }
    """.trimIndent()

            val rawJson = askNeural(deepSeekPrompt)
            println("🧠 ОТВЕТ НЕЙРОСЕТИ (RAW): $rawJson")

            val jsonRegex = Regex("\\{[\\s\\S]*\\}")
            val cleanJson = jsonRegex.find(rawJson)?.value ?: rawJson

            try {
                val recommendation = Json.decodeFromString<Recommendation>(cleanJson)
                val finalJson = Json.encodeToString(recommendation)
                call.respondText(finalJson, ContentType.Application.Json)
            } catch (e: Exception) {
                println("❌ Ошибка парсинга JSON от нейросети: $cleanJson")
                call.respond(HttpStatusCode.InternalServerError, "Не удалось сгенерировать рекомендации")
            }
        }
        post("/analyze-image") {
            var imageBytes: ByteArray? = null
            var userWeight: String? = null
            var userDescription: String? = null

            val multipart = call.receiveMultipart()
            multipart.forEachPart { part ->
                when (part) {
                    is PartData.FileItem -> {
                        if (part.name == "photo") {
                            imageBytes = part.streamProvider().readBytes()
                        }
                    }

                    is PartData.FormItem -> {
                        // Читаем дополнительные поля
                        when (part.name) {
                            "weight" -> userWeight = part.value.takeIf { it.isNotBlank() }
                            "description" -> userDescription = part.value.takeIf { it.isNotBlank() }
                        }
                    }

                    else -> {}
                }
                part.dispose() // Освобождаем ресурсы
            }

            if (imageBytes == null) {
                return@post call.respond(HttpStatusCode.BadRequest, "Фото не найдено")
            }

            val yandexRawText = application.analyzeWithYandexVision(imageBytes)

            // Формируем инструкции для нейросети
            val weightInstruction = if (!userWeight.isNullOrBlank()) {
                "Пользователь указал точный вес: $userWeight грамм. ИСПОЛЬЗУЙ ИМЕННО ЭТОТ ВЕС для расчета калорий, игнорируя оценку с фото."
            } else {
                "Пользователь НЕ указал вес. Выдели числовой вес (в граммах) из анализа фото."
            }

            val descriptionInstruction = if (!userDescription.isNullOrBlank()) {
                "Пользователь добавил описание: '$userDescription'. Учти это при определении блюда и расчете калорий."
            } else {
                ""
            }

            val deepSeekPrompt = """
        Нейросеть посмотрела на фото и сказала: "$yandexRawText".
        $weightInstruction
        $descriptionInstruction
        
        Твоя задача:
        1. Выделить чистое название блюда.
        2. Определить итоговый вес (в граммах).
        3. Рассчитать калорийность этой порции.
        
        Ответь СТРОГО в формате валидного JSON без markdown и пояснений:
        {
          "name": "Название блюда",
          "weight": 123.4,
          "calories": 567.8
        }
    """.trimIndent()

            val rawJson = askNeural(deepSeekPrompt)
            println("✅ ОТВЕТ DEEPSEEK: $rawJson")

            // Дополнительная очистка от возможного markdown (```json)
            val jsonRegex = Regex("\\{[\\s\\S]*\\}")
            val cleanJson = jsonRegex.find(rawJson)?.value ?: rawJson

            call.respondText(cleanJson, ContentType.Application.Json)
        }
    }
}
@Serializable
data class RequestDish(
    val name: String,
    val weight: Float
)
@Serializable
data class User(
    val id: Int? = null,
    val name: String,
    val gender: String,
    val height: Float,
    val weight: Float,
    val mode: String,
    val allergens: String = "" // Новое поле
)

@Serializable
data class DishRecommendation(
    val name: String,
    val calories: Float,
    val proteins: Float,
    val fats: Float,
    val carbs: Float,
    val fiber: Float,
    val description: String
)

@Serializable
data class Recommendation(
    val rec1: DishRecommendation,
    val rec2: DishRecommendation,
    val rec3: DishRecommendation,
    val rec4: DishRecommendation,
    val rec5: DishRecommendation
)


