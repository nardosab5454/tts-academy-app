package com.example.data.remote

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.util.UUID

enum class TutorMode(
  val modelName: String,
  val label: String,
  val shortName: String,
  val description: String,
  val temperature: Float,
  val thinkingLevel: ThinkingLevel,
  val systemRolePrompt: String
) {
  HYDROGEN(
    modelName = "gemini-4-hydrogen",
    label = "General • Hydrogen",
    shortName = "General",
    description = "Balanced real-time tutor for everyday study, concepts & exam prep",
    temperature = 0.65f,
    thinkingLevel = ThinkingLevel.LOW,
    systemRolePrompt = "You are the TTS Academy Academic Tutor (General Mode). Provide clear, well-structured, accurate university freshman explanations with step-by-step derivations, intuitive examples, and practical exam tips."
  ),
  FLASH_LITE(
    modelName = "gemini-3.5-flash-lite",
    label = "Fast • Flash Lite",
    shortName = "Fast",
    description = "Ultra-fast responses for quick definitions, flashcards & sanity checks",
    temperature = 0.5f,
    thinkingLevel = ThinkingLevel.MINIMAL,
    systemRolePrompt = "You are the TTS Academy Rapid Study Coach (Fast Mode). Give crisp, concise, high-signal answers focused on core formulas, key definitions, and quick takeaways so the student can revise quickly."
  ),
  ARGON(
    modelName = "gemini-4-argon",
    label = "Complex • Argon",
    shortName = "Interactive",
    description = "Complex interactive problem solving, Socratic hints & mistake diagnosis",
    temperature = 0.6f,
    thinkingLevel = ThinkingLevel.LOW,
    systemRolePrompt = "You are the TTS Academy Interactive STEM Coach (Interactive Mode). Walk through complex multi-step problems interactively, diagnose why specific MCQ distractors are wrong, check assumptions, and suggest a targeted next check question."
  ),
  CARBON(
    modelName = "gemini-3.8-flash",
    label = "Deep • Flash 3.8",
    shortName = "Deep",
    description = "Deep mathematical proofs, formal derivations & thorough synthesis",
    temperature = 0.45f,
    thinkingLevel = ThinkingLevel.LOW,
    systemRolePrompt = "You are the TTS Academy Honors Professor (Deep Reasoning Mode). Deliver rigorous, formal step-by-step proofs, complete derivations from first principles, boundary-condition checks, and high-level conceptual synthesis."
  )
}

data class TutorContextPayload(
  val studentName: String = "Student",
  val department: String = "Freshman University",
  val dailyGoalMinutes: Int = 45,
  val streakDays: Int = 1,
  val questionsAnswered: Int = 0,
  val overallAccuracyPercent: Int = 0,
  val weakTopicsSummary: String = "",
  val activeCourseCode: String? = null,
  val activeCourseTitle: String? = null,
  val activeCourseCategory: String? = null,
  val activeCourseDescription: String? = null,
  val courseTopicsSummary: String = "",
  val courseNotesSummary: String = "",
  val coursePastExamsSummary: String = "",
  val pinnedContextTitle: String? = null,
  val pinnedContextSnippet: String? = null,
  val includeAppContext: Boolean = true
)

data class StudyFlashcard(
  val id: String = "fc_${UUID.randomUUID().toString().take(8)}",
  val courseId: String,
  val courseCode: String,
  val frontPrompt: String,
  val backAnswer: String,
  val hint: String = "",
  val tag: String = "Concept",
  val isAiGenerated: Boolean = false
)

object GeminiTutorService {
  private const val TAG = "GeminiTutorService"
  private const val PRIMARY_TIMEOUT_MS = 25_000L
  private const val FALLBACK_TIMEOUT_MS = 35_000L
  private const val FALLBACK_MODEL_NAME = "gemini-3.5-flash-lite"

  private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
  private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
  private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded"
  )

  private val firebaseAi by lazy {
    Firebase.ai(backend = GenerativeBackend.googleAI())
  }

  private val flashcardSchema by lazy {
    Schema.obj(
      properties = mapOf(
        "deckTitle" to Schema.string(description = "Short title for the generated study flashcard deck"),
        "cards" to Schema.array(
          items = Schema.obj(
            properties = mapOf(
              "front" to Schema.string(description = "Concise exam-style question, term, or formula prompt"),
              "back" to Schema.string(description = "Clear, accurate university freshman answer or derivation"),
              "hint" to Schema.string(description = "Brief 1-line memory cue or formula hint"),
              "tag" to Schema.string(description = "Short category tag such as Formula, Theorem, Definition, or Exam Tip")
            ),
            optionalProperties = listOf("hint", "tag")
          ),
          description = "List of high-yield study flashcards"
        )
      ),
      optionalProperties = listOf("deckTitle")
    )
  }

  private fun flashcardConfig(level: ThinkingLevel) = generationConfig {
    responseMimeType = "application/json"
    responseSchema = flashcardSchema
    temperature = 0.55f
    maxOutputTokens = 4096
    thinkingConfig = thinkingConfig {
      thinkingLevel = level
    }
  }

  private val primaryFlashcardModel by lazy {
    firebaseAi.generativeModel(
      modelName = "gemini-4-hydrogen",
      generationConfig = flashcardConfig(ThinkingLevel.LOW)
    )
  }

  private val fallbackFlashcardModel by lazy {
    firebaseAi.generativeModel(
      modelName = FALLBACK_MODEL_NAME,
      generationConfig = flashcardConfig(ThinkingLevel.MINIMAL)
    )
  }

  private fun isTransientAiFailure(e: Exception): Boolean {
    if (e is RequestTimeoutException || e is QuotaExceededException) {
      return true
    }
    if (e is ServerException) {
      val message = e.message.orEmpty().lowercase()
      if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
        return false
      }
      return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
        TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
    }
    return false
  }

  private suspend fun <T> runWithFallback(
    primary: GenerativeModel,
    fallback: GenerativeModel,
    block: suspend (GenerativeModel) -> T
  ): T {
    try {
      return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
    } catch (e: TimeoutCancellationException) {
      currentCoroutineContext().ensureActive()
      Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back to $FALLBACK_MODEL_NAME", e)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      if (!isTransientAiFailure(e)) {
        throw e
      }
      Log.w(TAG, "Primary model hit transient error; falling back to $FALLBACK_MODEL_NAME", e)
    }
    return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
  }

  /**
   * Streams real-time, context-aware multi-turn chat chunks from Firebase AI Logic (`Firebase.ai`)
   * with explicit ThinkingLevel configuration and split-timeout automatic failover to Flash-Lite.
   */
  fun streamTutorResponse(
    prompt: String,
    mode: TutorMode,
    contextPayload: TutorContextPayload,
    history: List<Pair<String, Boolean>> // Pair(text, isUser)
  ): Flow<String> = flow {
    val cleanPrompt = prompt.trim()
    require(cleanPrompt.isNotEmpty()) { "Prompt cannot be empty." }

    val systemText = buildSystemInstruction(mode, contextPayload)
    val systemContent = content { text(systemText) }

    val primaryModel = firebaseAi.generativeModel(
      modelName = mode.modelName,
      generationConfig = generationConfig {
        temperature = mode.temperature
        topP = 0.95f
        maxOutputTokens = 2048
        thinkingConfig = thinkingConfig {
          thinkingLevel = mode.thinkingLevel
        }
      },
      systemInstruction = systemContent
    )

    val fallbackModel = firebaseAi.generativeModel(
      modelName = FALLBACK_MODEL_NAME,
      generationConfig = generationConfig {
        temperature = mode.temperature
        topP = 0.95f
        maxOutputTokens = 2048
        thinkingConfig = thinkingConfig {
          thinkingLevel = ThinkingLevel.MINIMAL
        }
      },
      systemInstruction = systemContent
    )

    val chatHistory = buildSanitizedHistory(history)
    val contextualUserTurn = buildString {
      if (contextPayload.includeAppContext && !contextPayload.pinnedContextSnippet.isNullOrBlank()) {
        append("[Focused Academic Item: ${contextPayload.pinnedContextTitle ?: "Study Reference"}]\n")
        append(contextPayload.pinnedContextSnippet.trim())
        append("\n\n")
      }
      append(cleanPrompt)
    }

    suspend fun streamFromModel(model: GenerativeModel): String {
      val chat = model.startChat(history = chatHistory)
      val accumulated = StringBuilder()
      chat.sendMessageStream(contextualUserTurn).collect { chunk ->
        val delta = chunk.text.orEmpty()
        if (delta.isNotEmpty()) {
          accumulated.append(delta)
          emit(accumulated.toString())
        }
      }
      return accumulated.toString()
    }

    try {
      val output = if (mode == TutorMode.FLASH_LITE) {
        withTimeout(FALLBACK_TIMEOUT_MS) { streamFromModel(primaryModel) }
      } else {
        runWithFallback(primaryModel, fallbackModel) { model ->
          streamFromModel(model)
        }
      }
      if (output.isBlank()) {
        throw IllegalStateException("Gemini (${mode.modelName}) returned an empty response. Please try again.")
      }
    } catch (e: TimeoutCancellationException) {
      Log.e(TAG, "Streaming inference timed out for ${mode.modelName}", e)
      throw IllegalStateException("Response timed out. Check your connection or try Fast mode.", e)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "Firebase AI chat error (${mode.modelName})", e)
      throw e
    }
  }.flowOn(Dispatchers.IO)

  /**
   * Generates structured exam-focused flashcards for a course or focus topic via Firebase AI Logic
   * using Schema.obj + streaming JSON accumulation and automatic split-timeout failover.
   */
  suspend fun generateAiFlashcards(
    courseId: String,
    courseCode: String,
    courseTitle: String,
    focusTopic: String,
    referenceNotesSummary: String = "",
    cardCount: Int = 6
  ): List<StudyFlashcard> = withContext(Dispatchers.IO) {
    val safeCount = cardCount.coerceIn(3, 10)
    val cleanFocus = focusTopic.trim().take(200)
    val prompt = buildString {
      appendLine("Create $safeCount high-yield university freshman study flashcards for $courseCode ($courseTitle).")
      if (cleanFocus.isNotBlank()) {
        appendLine("Focus specifically on: $cleanFocus.")
      }
      if (referenceNotesSummary.isNotBlank()) {
        appendLine("Use these verified course notes as grounding:")
        appendLine(referenceNotesSummary.take(1800))
      }
      appendLine("Keep each front prompt concise and testable, and each back answer accurate, clear, and exam-ready.")
    }

    try {
      val rawJson = runWithFallback(primaryFlashcardModel, fallbackFlashcardModel) { model ->
        val buffer = StringBuilder()
        model.generateContentStream(prompt).collect { chunk ->
          val delta = chunk.text
          if (!delta.isNullOrEmpty()) {
            buffer.append(delta)
          }
        }
        buffer.toString()
      }
      if (rawJson.isBlank()) {
        throw IllegalStateException("AI returned an empty flashcard response. Please try again.")
      }
      parseFlashcardsJson(rawJson, courseId, courseCode)
    } catch (e: TimeoutCancellationException) {
      Log.e(TAG, "Flashcard generation timed out", e)
      throw IllegalStateException("Flashcard generation timed out. Please try again.", e)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "Failed to generate flashcards", e)
      throw e
    }
  }

  internal fun parseFlashcardsJson(
    rawJson: String,
    courseId: String,
    courseCode: String
  ): List<StudyFlashcard> {
    val cleaned = rawJson
      .trim()
      .removePrefix("```json")
      .removePrefix("```JSON")
      .removePrefix("```")
      .removeSuffix("```")
      .trim()
    if (cleaned.isEmpty()) return emptyList()

    val root = JSONObject(cleaned)
    val cardsArray = root.optJSONArray("cards") ?: root.optJSONArray("flashcards") ?: return emptyList()
    val result = mutableListOf<StudyFlashcard>()
    for (i in 0 until cardsArray.length()) {
      val item = cardsArray.optJSONObject(i) ?: continue
      val front = item.optString("front").ifBlank { item.optString("frontPrompt") }.trim()
      val back = item.optString("back").ifBlank { item.optString("backAnswer") }.trim()
      val hint = item.optString("hint").trim()
      val tag = item.optString("tag").trim().ifBlank { "AI Card" }
      if (front.isNotEmpty() && back.isNotEmpty()) {
        result.add(
          StudyFlashcard(
            id = "ai_fc_${UUID.randomUUID().toString().take(8)}",
            courseId = courseId,
            courseCode = courseCode,
            frontPrompt = front,
            backAnswer = back,
            hint = hint,
            tag = tag,
            isAiGenerated = true
          )
        )
      }
    }
    return result
  }

  internal fun buildSystemInstruction(
    mode: TutorMode,
    ctx: TutorContextPayload
  ): String = buildString {
    appendLine(mode.systemRolePrompt)
    appendLine()
    appendLine("Core Behavioral Rules:")
    appendLine("- Answer directly and accurately based on verified academic principles and the student's live TTS Academy context.")
    appendLine("- Keep mathematical formulas and step-by-step derivations crystal clear in readable plain text / Markdown.")
    appendLine("- Respect prior conversation turns seamlessly for multi-turn follow-up questions.")
    appendLine("- Do NOT invent fake course facts; if something is outside the provided syllabus summary, state standard university knowledge clearly.")

    if (ctx.includeAppContext) {
      appendLine()
      appendLine("=== LIVE STUDENT CONTEXT ===")
      appendLine("Student: ${ctx.studentName} | Department: ${ctx.department}")
      appendLine("Study Progress: ${ctx.questionsAnswered} questions answered, ${ctx.overallAccuracyPercent}% accuracy, ${ctx.streakDays}-day streak, Daily Goal: ${ctx.dailyGoalMinutes} mins/day.")
      if (ctx.weakTopicsSummary.isNotBlank()) {
        appendLine("Topics Needing Practice (Weak Areas): ${ctx.weakTopicsSummary}")
      }

      if (!ctx.activeCourseTitle.isNullOrBlank()) {
        appendLine()
        appendLine("=== ACTIVE COURSE SYLLABUS & CONTENT ===")
        appendLine("Course: ${ctx.activeCourseCode.orEmpty()} - ${ctx.activeCourseTitle} (${ctx.activeCourseCategory.orEmpty()})")
        if (!ctx.activeCourseDescription.isNullOrBlank()) {
          appendLine("Course Overview: ${ctx.activeCourseDescription}")
        }
        if (ctx.courseTopicsSummary.isNotBlank()) {
          appendLine("Chapters / Sections: ${ctx.courseTopicsSummary}")
        }
        if (ctx.courseNotesSummary.isNotBlank()) {
          appendLine("Published Lecture Notes & Formulas:")
          appendLine(ctx.courseNotesSummary)
        }
        if (ctx.coursePastExamsSummary.isNotBlank()) {
          appendLine("Available Past Exams: ${ctx.coursePastExamsSummary}")
        }
      }
    }
  }

  internal fun buildSanitizedHistory(history: List<Pair<String, Boolean>>): List<Content> {
    val sanitized = mutableListOf<Pair<String, String>>()
    var lastRole: String? = null
    for ((msgText, isUser) in history.takeLast(12)) {
      val clean = msgText.trim()
      if (clean.isBlank()) continue
      val role = if (isUser) "user" else "model"
      if (role != lastRole) {
        sanitized.add(role to clean)
        lastRole = role
      }
    }
    // History must start with a user turn and end on a model turn before the new user prompt
    while (sanitized.isNotEmpty() && sanitized.first().first != "user") {
      sanitized.removeAt(0)
    }
    while (sanitized.isNotEmpty() && sanitized.last().first == "user") {
      sanitized.removeAt(sanitized.lastIndex)
    }
    return sanitized.map { (role, text) ->
      content(role = role) { text(text) }
    }
  }
}
