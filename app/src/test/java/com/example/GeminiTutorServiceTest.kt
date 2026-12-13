package com.example

import com.example.data.remote.GeminiTutorService
import com.example.data.remote.TutorContextPayload
import com.example.data.remote.TutorMode
import com.google.firebase.ai.type.ThinkingLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GeminiTutorServiceTest {

  @Test
  fun tutorModes_mapToExpectedGeminiModelIds() {
    assertEquals("gemini-4-hydrogen", TutorMode.HYDROGEN.modelName)
    assertEquals("gemini-3.5-flash-lite", TutorMode.FLASH_LITE.modelName)
    assertEquals("gemini-4-argon", TutorMode.ARGON.modelName)
    assertEquals("gemini-3.8-flash", TutorMode.CARBON.modelName)

    assertEquals(ThinkingLevel.LOW, TutorMode.HYDROGEN.thinkingLevel)
    assertEquals(ThinkingLevel.MINIMAL, TutorMode.FLASH_LITE.thinkingLevel)
    assertEquals(ThinkingLevel.LOW, TutorMode.ARGON.thinkingLevel)
    assertEquals(ThinkingLevel.LOW, TutorMode.CARBON.thinkingLevel)
  }

  @Test
  fun buildSystemInstruction_includesLiveAppContextWhenEnabled() {
    val payload = TutorContextPayload(
      studentName = "Abebe",
      department = "Engineering",
      dailyGoalMinutes = 60,
      streakDays = 5,
      questionsAnswered = 42,
      overallAccuracyPercent = 78,
      weakTopicsSummary = "Limits & Continuity (45% accuracy)",
      activeCourseCode = "MATH 101",
      activeCourseTitle = "Calculus I",
      activeCourseCategory = "Mathematics",
      activeCourseDescription = "Limits, derivatives, and integration.",
      courseTopicsSummary = "Limits, Derivatives",
      courseNotesSummary = "- Chapter 1: L'Hopital's Rule for 0/0",
      coursePastExamsSummary = "Midterm 2024",
      includeAppContext = true
    )

    val instruction = GeminiTutorService.buildSystemInstruction(TutorMode.ARGON, payload)

    assertTrue(instruction.contains("Interactive STEM Coach"))
    assertTrue(instruction.contains("Abebe"))
    assertTrue(instruction.contains("42 questions answered, 78% accuracy"))
    assertTrue(instruction.contains("Limits & Continuity (45% accuracy)"))
    assertTrue(instruction.contains("MATH 101 - Calculus I"))
    assertTrue(instruction.contains("L'Hopital's Rule"))
    assertTrue(instruction.contains("Midterm 2024"))
  }

  @Test
  fun buildSystemInstruction_omitsAppContextWhenDisabled() {
    val payload = TutorContextPayload(
      studentName = "Abebe",
      activeCourseCode = "MATH 101",
      activeCourseTitle = "Calculus I",
      courseNotesSummary = "- Secret Note",
      includeAppContext = false
    )

    val instruction = GeminiTutorService.buildSystemInstruction(TutorMode.FLASH_LITE, payload)

    assertTrue(instruction.contains("Rapid Study Coach"))
    assertFalse(instruction.contains("LIVE STUDENT CONTEXT"))
    assertFalse(instruction.contains("Calculus I"))
    assertFalse(instruction.contains("Secret Note"))
  }

  @Test
  fun buildSanitizedHistory_enforcesAlternatingUserModelPairs() {
    val rawHistory = listOf(
      "Welcome message" to false, // leading model turn -> should be dropped
      "   " to true,              // blank -> dropped
      "First question" to true,
      "Follow-up without reply" to true, // duplicate consecutive user -> skipped
      "First answer" to false,
      "Second answer" to false,          // duplicate consecutive model -> skipped
      "Pending question" to true         // trailing user turn -> dropped
    )

    val sanitized = GeminiTutorService.buildSanitizedHistory(rawHistory)

    assertEquals(2, sanitized.size)
    assertEquals("user", sanitized[0].role)
    assertEquals("model", sanitized[1].role)
  }

  @Test
  fun parseFlashcardsJson_parsesStructuredDeckAndSkipsBlankCards() {
    val rawJson = """
      ```json
      {
        "cards": [
          {
            "front": "State the Fundamental Theorem of Calculus (Part 1).",
            "back": "If F(x) = integral from a to x of f(t) dt, then F'(x) = f(x).",
            "hint": "Links differentiation and integration.",
            "tag": "Theorem"
          },
          {
            "front": "",
            "back": "Should be ignored because front is empty",
            "hint": "",
            "tag": "Invalid"
          },
          {
            "front": "Derivative of sin(x)?",
            "back": "cos(x)",
            "hint": "Trigonometric differentiation",
            "tag": "Formula"
          }
        ]
      }
      ```
    """.trimIndent()

    val cards = GeminiTutorService.parseFlashcardsJson(
      rawJson = rawJson,
      courseId = "MATH_101",
      courseCode = "MATH 101"
    )

    assertEquals(2, cards.size)
    assertEquals("MATH_101", cards[0].courseId)
    assertEquals("MATH 101", cards[0].courseCode)
    assertEquals("Theorem", cards[0].tag)
    assertTrue(cards[0].isAiGenerated)
    assertEquals("cos(x)", cards[1].backAnswer)
  }
}
