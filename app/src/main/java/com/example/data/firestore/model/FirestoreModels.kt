package com.example.data.firestore.model

import com.example.data.local.model.AccessCodeEntity
import com.example.data.local.model.AnnouncementEntity
import com.example.data.local.model.BookmarkEntity
import com.example.data.local.model.CourseEntity
import com.example.data.local.model.NoteEntity
import com.example.data.local.model.PastExamEntity
import com.example.data.local.model.QuestionEntity
import com.example.data.local.model.QuizAttemptEntity
import com.example.data.local.model.TopicEntity
import com.example.data.local.model.UserEntity
import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.PropertyName
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class FirestoreUserProfile(
  val id: String = "",
  val userId: String = "",
  val email: String = "",
  val name: String = "",
  val role: String = "STUDENT",
  val department: String = "",
  val studentId: String = "",
  val isPremium: Boolean = false,
  val activationCode: String = "",
  val passwordHash: String = "",
  val questionsAnsweredCount: Long = 0L,
  val correctAnswersCount: Long = 0L,
  val enrolledCourses: List<String> = emptyList(),
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null
) {
  fun toEntity(): UserEntity {
    val cleanId = if (userId.isNotBlank()) userId else id
    return UserEntity(
      id = cleanId,
      name = name.ifBlank { "TTS Student" },
      email = email,
      password = "",
      studentId = studentId.ifBlank { "STU-${cleanId.take(4).uppercase()}" },
      department = department.ifBlank { "General Freshman Studies" },
      role = role.ifBlank { "STUDENT" },
      isPremium = isPremium,
      activationCode = activationCode.ifBlank { null },
      questionsAnsweredCount = questionsAnsweredCount.toInt(),
      correctAnswersCount = correctAnswersCount.toInt(),
      createdAt = createdAt?.toDate()?.time ?: System.currentTimeMillis()
    )
  }
}

@Keep
@IgnoreExtraProperties
data class FirestoreAnnouncement(
  val id: String = "",
  val title: String = "",
  val content: String = "",
  val category: String = "GENERAL",
  val author: String = "TTS Directorate",
  val isUrgent: Boolean = false,
  val isPublished: Boolean = true,
  @ServerTimestamp val createdAt: Timestamp? = null
) {
  fun toEntity(): AnnouncementEntity {
    return AnnouncementEntity(
      id = id,
      title = title,
      message = content,
      category = category.ifBlank { "GENERAL" },
      isUrgent = isUrgent,
      isPublished = isPublished,
      createdAt = createdAt?.toDate()?.time ?: System.currentTimeMillis()
    )
  }
}

@Keep
@IgnoreExtraProperties
data class FirestoreCourse(
  val id: String = "",
  val code: String = "",
  val title: String = "",
  val description: String = "",
  val category: String = "STEM",
  val iconName: String = "calculate",
  val totalQuestions: Long = 0L,
  val totalNotes: Long = 0L,
  val isPublished: Boolean = true,
  val orderIndex: Long = 0L,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null
) {
  fun toEntity(): CourseEntity {
    return CourseEntity(
      id = id,
      code = code,
      title = title,
      description = description,
      category = category.ifBlank { "STEM" },
      iconName = iconName.ifBlank { "calculate" },
      totalQuestions = totalQuestions.toInt(),
      totalNotes = totalNotes.toInt(),
      isPublished = isPublished,
      orderIndex = orderIndex.toInt()
    )
  }
}

@Keep
@IgnoreExtraProperties
data class FirestoreTopic(
  val id: String = "",
  val courseId: String = "",
  val title: String = "",
  val description: String = "",
  val orderIndex: Long = 0L,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null
) {
  fun toEntity(): TopicEntity {
    return TopicEntity(
      id = id,
      courseId = courseId,
      title = title,
      description = description,
      orderIndex = orderIndex.toInt()
    )
  }
}

fun TopicEntity.toFirestore(): FirestoreTopic {
  return FirestoreTopic(
    id = id,
    courseId = courseId,
    title = title,
    description = description,
    orderIndex = orderIndex.toLong()
  )
}

@Keep
@IgnoreExtraProperties
data class FirestoreQuestion(
  val id: String = "",
  val courseId: String = "",
  val topicId: String = "T_GEN",
  val questionText: String = "",
  val optionA: String = "",
  val optionB: String = "",
  val optionC: String = "",
  val optionD: String = "",
  val correctAnswer: String = "A",
  val explanationGeneral: String = "",
  val explanationA: String = "",
  val explanationB: String = "",
  val explanationC: String = "",
  val explanationD: String = "",
  val difficulty: String = "MEDIUM",
  val isPastExam: Boolean = false,
  val examYear: String = "",
  val examType: String = "",
  val isVerified: Boolean = true,
  val isPublished: Boolean = true,
  @ServerTimestamp val createdAt: Timestamp? = null
) {
  fun toEntity(): QuestionEntity {
    return QuestionEntity(
      id = id,
      courseId = courseId,
      topicId = topicId.ifBlank { "T_GEN" },
      questionText = questionText,
      optionA = optionA,
      optionB = optionB,
      optionC = optionC,
      optionD = optionD,
      correctAnswer = correctAnswer,
      explanationGeneral = explanationGeneral,
      explanationA = explanationA,
      explanationB = explanationB,
      explanationC = explanationC,
      explanationD = explanationD,
      difficulty = difficulty,
      isPastExam = isPastExam,
      examYear = examYear,
      examType = examType,
      isVerified = isVerified,
      isPublished = isPublished
    )
  }
}

@Keep
@IgnoreExtraProperties
data class FirestoreNote(
  val id: String = "",
  val courseId: String = "",
  val topicId: String = "T_GEN",
  val title: String = "",
  val chapterNumber: Long = 1L,
  val summary: String = "",
  val keyFormulas: String = "",
  val contentMarkdown: String = "",
  val isPublished: Boolean = true,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null
) {
  fun toEntity(): NoteEntity {
    return NoteEntity(
      id = id,
      courseId = courseId,
      topicId = topicId.ifBlank { "T_GEN" },
      title = title,
      chapterNumber = chapterNumber.toInt().coerceAtLeast(1),
      summary = summary,
      keyFormulas = keyFormulas,
      contentMarkdown = contentMarkdown,
      isPublished = isPublished,
      createdAt = createdAt?.toDate()?.time ?: System.currentTimeMillis()
    )
  }
}

@Keep
@IgnoreExtraProperties
data class FirestorePastExam(
  val id: String = "",
  val courseId: String = "",
  val university: String = "Addis Ababa University (AAU)",
  val academicYear: String = "",
  val semester: String = "Semester 1",
  val examType: String = "FINAL",
  val title: String = "",
  val instructions: String = "",
  val totalQuestions: Long = 0L,
  val durationMinutes: Long = 60L,
  val isDigitized: Boolean = true,
  val isVerified: Boolean = true,
  val documentSummary: String = "",
  val isPublished: Boolean = true,
  @ServerTimestamp val createdAt: Timestamp? = null
) {
  fun toEntity(): PastExamEntity {
    return PastExamEntity(
      id = id,
      courseId = courseId,
      university = university.ifBlank { "Addis Ababa University (AAU)" },
      academicYear = academicYear,
      semester = semester,
      examType = examType,
      title = title,
      instructions = instructions,
      totalQuestions = totalQuestions.toInt(),
      durationMinutes = durationMinutes.toInt(),
      isDigitized = isDigitized,
      isVerified = isVerified,
      documentSummary = documentSummary,
      isPublished = isPublished
    )
  }
}

@Keep
@IgnoreExtraProperties
data class FirestoreAccessCode(
  val code: String = "",
  val createdByAdminId: String = "admin_1",
  val isRedeemed: Boolean = false,
  val redeemedByUserId: String = "",
  val redeemedByEmail: String = "",
  val note: String = "Permanent Academic Pass",
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val expiresAt: Timestamp? = null,
  @ServerTimestamp val redeemedAt: Timestamp? = null
) {
  fun toEntity(): AccessCodeEntity {
    return AccessCodeEntity(
      code = code,
      createdByAdminId = createdByAdminId,
      isRedeemed = isRedeemed,
      redeemedByUserId = redeemedByUserId.ifBlank { null },
      redeemedByEmail = redeemedByEmail.ifBlank { null },
      note = note,
      createdAt = createdAt?.toDate()?.time ?: System.currentTimeMillis()
    )
  }
}

@Keep
@IgnoreExtraProperties
data class FirestoreQuizAttempt(
  val id: String = "",
  val userId: String = "",
  val courseId: String = "",
  val courseTitle: String = "",
  val topicId: String = "",
  val topicTitle: String = "",
  val examId: String = "",
  @get:PropertyName("isExamMode") @PropertyName("isExamMode") val isExamMode: Boolean = false,
  val score: Long = 0L,
  val incorrectCount: Long = 0L,
  val totalQuestions: Long = 0L,
  val percentage: Long = 0L,
  val timeSpentSeconds: Long = 0L,
  val answersJson: String = "",
  @ServerTimestamp val completedAt: Timestamp? = null
) {
  fun toEntity(fallbackUserId: String = ""): QuizAttemptEntity {
    val total = totalQuestions.toInt().coerceAtLeast(1)
    val correct = score.toInt().coerceIn(0, total)
    val incorrect = if (incorrectCount > 0L) incorrectCount.toInt().coerceIn(0, total) else (total - correct).coerceAtLeast(0)
    return QuizAttemptEntity(
      id = id,
      userId = userId.ifBlank { fallbackUserId },
      courseId = courseId,
      courseTitle = courseTitle.ifBlank { courseId },
      topicId = topicId.ifBlank { null },
      topicTitle = topicTitle.ifBlank { null },
      examId = examId.ifBlank { null },
      isExamMode = isExamMode,
      totalQuestions = total,
      correctCount = correct,
      incorrectCount = incorrect,
      scorePercent = percentage.toInt().coerceIn(0, 100),
      timeSpentSeconds = timeSpentSeconds.toInt().coerceAtLeast(0),
      timestamp = completedAt?.toDate()?.time ?: System.currentTimeMillis(),
      answersJson = answersJson
    )
  }
}

@Keep
@IgnoreExtraProperties
data class FirestoreBookmark(
  val id: String = "",
  val userId: String = "",
  val itemType: String = "QUESTION",
  val questionId: String = "",
  val courseId: String = "",
  val courseTitle: String = "",
  val topicId: String = "",
  val title: String = "",
  @ServerTimestamp val savedAt: Timestamp? = null
) {
  fun toEntity(fallbackUserId: String = ""): BookmarkEntity {
    val cleanType = if (itemType.equals("NOTE", ignoreCase = true)) "NOTE" else "QUESTION"
    return BookmarkEntity(
      id = id,
      userId = userId.ifBlank { fallbackUserId },
      itemType = cleanType,
      itemId = questionId.ifBlank { id },
      courseId = courseId,
      courseTitle = courseTitle.ifBlank { courseId },
      title = title.ifBlank { if (cleanType == "NOTE") "Saved Revision Note" else "Saved Question" },
      timestamp = savedAt?.toDate()?.time ?: System.currentTimeMillis()
    )
  }
}

@Keep
@IgnoreExtraProperties
data class FirestoreStudyNote(
  val id: String = "",
  val userId: String = "",
  val courseId: String = "",
  val title: String = "",
  val content: String = "",
  val tags: List<String> = emptyList(),
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null
)
