package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.SeedData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("TTS Academy", appName)
  }

  @Test
  fun `verify freshman curriculum seed courses count`() {
    val courses = SeedData.getCourses()
    assertTrue("Curriculum should have 11 to 13 courses", courses.size in 11..13)
    val math = courses.find { it.code == "MATH 101" }
    assertNotNull("MATH 101 should exist", math)
    assertEquals("Calculus I", math?.title)
  }

  @Test
  fun `verify question structure with choice explanations`() {
    val questions = SeedData.getQuestions()
    assertTrue("Questions list should not be empty", questions.isNotEmpty())
    questions.forEach { q ->
      assertTrue("Question text should not be empty", q.questionText.isNotBlank())
      assertTrue("Option A should not be empty", q.optionA.isNotBlank())
      assertTrue("Option B should not be empty", q.optionB.isNotBlank())
      assertTrue("Option C should not be empty", q.optionC.isNotBlank())
      assertTrue("Option D should not be empty", q.optionD.isNotBlank())
      assertTrue("Correct answer should be A, B, C, or D", q.correctAnswer in listOf("A", "B", "C", "D"))
      assertTrue("General explanation must be present", q.explanationGeneral.isNotBlank())
      assertTrue("Explanation for A must be present", q.explanationA.isNotBlank())
      assertTrue("Explanation for B must be present", q.explanationB.isNotBlank())
      assertTrue("Explanation for C must be present", q.explanationC.isNotBlank())
      assertTrue("Explanation for D must be present", q.explanationD.isNotBlank())
    }
  }

  @Test
  fun `verify no hardcoded user credentials or static access codes are seeded`() {
    val users = SeedData.getDefaultUsers()
    assertTrue("No hardcoded default user accounts should be bundled in SeedData", users.isEmpty())
    val codes = SeedData.getAccessCodes()
    assertTrue("No static starter access codes should be bundled in SeedData", codes.isEmpty())
  }

  @Test
  fun `verify room persistence of study materials and offline quiz progress`() = kotlinx.coroutines.runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db = androidx.room.Room.inMemoryDatabaseBuilder(context, com.example.data.local.AppDatabase::class.java)
      .allowMainThreadQueries()
      .build()

    com.example.data.local.AppDatabase.populateDatabase(db)
    val repo = com.example.data.repository.TtsRepository(db)
    repo.initialize()

    val stats = repo.getOfflineCacheStats("student_1")
    assertTrue("Courses should be cached locally in Room", stats.cachedCoursesCount > 0)
    assertTrue("Questions should be cached locally in Room", stats.cachedQuestionsCount > 0)
    assertTrue("Notes should be cached locally in Room", stats.cachedNotesCount > 0)
    assertTrue("Past exams should be cached locally in Room", stats.cachedPastExamsCount > 0)
    assertTrue("System should report offline ready", stats.isOfflineReady)

    // Record offline quiz attempt
    val testAttempt = com.example.data.local.model.QuizAttemptEntity(
      id = "test_offline_attempt",
      userId = "student_1",
      courseId = "math101",
      courseTitle = "Calculus I",
      topicId = "derivatives",
      topicTitle = "Derivatives",
      examId = null,
      isExamMode = false,
      totalQuestions = 5,
      correctCount = 4,
      incorrectCount = 1,
      scorePercent = 80,
      timeSpentSeconds = 120,
      answersJson = "q1:A:true;q2:B:false"
    )

    repo.recordQuizAttempt(testAttempt)
    val savedAttempts = db.quizAttemptDao().getAttemptsForUser("student_1")
    assertEquals(1, savedAttempts.size)
    assertEquals(80, savedAttempts[0].scorePercent)
    assertEquals("Calculus I", savedAttempts[0].courseTitle)

    val updatedStats = repo.getOfflineCacheStats("student_1")
    assertEquals(1, updatedStats.cachedQuizAttemptsCount)

    db.close()
  }

  @Test
  fun `verify offline access requires resource to be downloaded`() = kotlinx.coroutines.runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db = androidx.room.Room.inMemoryDatabaseBuilder(context, com.example.data.local.AppDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    com.example.data.local.AppDatabase.populateDatabase(db)
    val repo = com.example.data.repository.TtsRepository(db)
    repo.initialize()

    val testStudentId = "test_student_123"

    // 1. Before downloading, resource is not downloaded
    val beforeDownload = repo.isResourceDownloaded(testStudentId, "NOTE", "note_math_01", "math101")
    org.junit.Assert.assertFalse("Resource must NOT be marked downloaded initially", beforeDownload)

    // 2. Mark specific note as downloaded (simulating online first-time access or download)
    repo.markResourceDownloaded(testStudentId, "NOTE", "note_math_01")
    val afterDownload = repo.isResourceDownloaded(testStudentId, "NOTE", "note_math_01")
    assertTrue("Specific note must now be marked downloaded", afterDownload)

    // Other notes remain un-downloaded
    val otherNote = repo.isResourceDownloaded(testStudentId, "NOTE", "note_phys_01")
    org.junit.Assert.assertFalse("Other note should remain un-downloaded", otherNote)

    // 3. Mark course as downloaded
    repo.markResourceDownloaded(testStudentId, "COURSE", "phys101", "phys101")
    val courseItem = repo.isResourceDownloaded(testStudentId, "NOTE", "note_phys_01", "phys101")
    assertTrue("Item belonging to downloaded course must be accessible offline", courseItem)

    db.close()
  }

  @Test
  fun `verify access code redemption requires internet and role updates require admin session`() = kotlinx.coroutines.runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db = androidx.room.Room.inMemoryDatabaseBuilder(context, com.example.data.local.AppDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    com.example.data.local.AppDatabase.populateDatabase(db)
    val repo = com.example.data.repository.TtsRepository(db)
    repo.initialize()

    // Role change without an authenticated Firebase Admin session must fail
    val roleRes = repo.setUserRole("stu_1", "ADMIN")
    assertTrue("Role change without Firebase Admin session must fail", roleRes.isFailure)

    // Offline code redemption must fail
    val redeemRes = repo.redeemAccessCode("stu_1", "stu_1@tts.edu", "739104")
    assertTrue("Code redemption while offline must fail", redeemRes.isFailure)
    assertTrue("Error message must state internet is required",
      redeemRes.exceptionOrNull()?.message?.contains("internet", ignoreCase = true) == true)

    db.close()
  }

  @Test
  fun `verify course and section hierarchy management and curriculum synchronization`() = kotlinx.coroutines.runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db = androidx.room.Room.inMemoryDatabaseBuilder(context, com.example.data.local.AppDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    com.example.data.local.AppDatabase.populateDatabase(db)
    val repo = com.example.data.repository.TtsRepository(db)
    repo.initialize()

    // 1. Admin creates a new course
    val newCourse = com.example.data.local.model.CourseEntity(
      id = "COSC_101",
      code = "COSC 101",
      title = "Introduction to Computer Science",
      description = "Algorithms, programming paradigms, and data structures.",
      category = "COMPUTING",
      iconName = "code",
      totalQuestions = 0,
      totalNotes = 0,
      isPublished = true,
      orderIndex = 14
    )
    repo.saveCourse(newCourse)

    val retrievedCourse = repo.getCourseById("COSC_101")
    assertNotNull("New course must be persisted", retrievedCourse)
    assertEquals("Introduction to Computer Science", retrievedCourse?.title)

    // 2. Admin creates two sections (topics) within the course
    val section1 = com.example.data.local.model.TopicEntity(
      id = "SEC_ALGO",
      courseId = "COSC_101",
      title = "Algorithms & Complexity",
      description = "Big O notation and sorting algorithms",
      orderIndex = 1
    )
    val section2 = com.example.data.local.model.TopicEntity(
      id = "SEC_DATA",
      courseId = "COSC_101",
      title = "Data Structures",
      description = "Arrays, Linked Lists, Trees, and Hash Maps",
      orderIndex = 2
    )
    repo.saveTopic(section1)
    repo.saveTopic(section2)

    val courseSections = repo.getTopicsForCourse("COSC_101")
    assertEquals("Course must have 2 sections", 2, courseSections.size)
    assertTrue("Algorithms section exists", courseSections.any { it.id == "SEC_ALGO" })
    assertTrue("Data Structures section exists", courseSections.any { it.id == "SEC_DATA" })

    // 3. Admin creates question and note inside section 1
    val question = com.example.data.local.model.QuestionEntity(
      id = "Q_ALGO_1",
      courseId = "COSC_101",
      topicId = "SEC_ALGO",
      questionText = "What is the worst-case time complexity of QuickSort?",
      optionA = "O(n log n)",
      optionB = "O(n^2)",
      optionC = "O(n)",
      optionD = "O(1)",
      correctAnswer = "B",
      explanationGeneral = "QuickSort exhibits O(n^2) when poor pivot choices occur.",
      explanationA = "O(n log n) is best and average case.",
      explanationB = "O(n^2) is worst-case.",
      explanationC = "O(n) is linear scan.",
      explanationD = "O(1) is constant time.",
      difficulty = "MEDIUM",
      isPastExam = false,
      isVerified = true,
      isPublished = true
    )
    repo.saveQuestion(question)

    val note = com.example.data.local.model.NoteEntity(
      id = "NOTE_ALGO_1",
      courseId = "COSC_101",
      topicId = "SEC_ALGO",
      title = "Big-O Asymptotic Analysis",
      summary = "Foundations of computational complexity",
      contentMarkdown = "Big-O gives an upper bound on growth rate.",
      keyFormulas = "T(n) <= c * f(n)",
      readTimeMinutes = 8,
      isPublished = true
    )
    repo.saveNote(note)

    // Verify retrieval under course
    val savedQuestions = repo.getQuestionsForCourse("COSC_101")
    assertEquals(1, savedQuestions.size)
    assertEquals("SEC_ALGO", savedQuestions[0].topicId)

    val savedNotes = repo.getNotesForCourse("COSC_101")
    assertEquals(1, savedNotes.size)
    assertEquals("SEC_ALGO", savedNotes[0].topicId)

    // 4. Update section title
    val updatedSection1 = section1.copy(title = "Algorithms & Time Complexity")
    repo.saveTopic(updatedSection1)
    val refreshedSections = repo.getTopicsForCourse("COSC_101")
    assertEquals("Algorithms & Time Complexity", refreshedSections.find { it.id == "SEC_ALGO" }?.title)

    // 5. Delete section 2
    repo.deleteTopic("SEC_DATA")
    val sectionsAfterDelete = repo.getTopicsForCourse("COSC_101")
    assertEquals(1, sectionsAfterDelete.size)
    org.junit.Assert.assertNull(sectionsAfterDelete.find { it.id == "SEC_DATA" })

    // 6. Delete course and ensure cleanup
    repo.deleteCourse("COSC_101")
    org.junit.Assert.assertNull("Deleted course must no longer exist", repo.getCourseById("COSC_101"))
    val remainingSections = repo.getTopicsForCourse("COSC_101")
    assertEquals(0, remainingSections.size)

    db.close()
  }

  @Test
  fun `verify revision notes are sorted chronologically by chapter number from chapter 1 to last`() = kotlinx.coroutines.runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db = androidx.room.Room.inMemoryDatabaseBuilder(context, com.example.data.local.AppDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    com.example.data.local.AppDatabase.populateDatabase(db)
    val repo = com.example.data.repository.TtsRepository(db)
    repo.initialize()

    // 1. Math 101 notes seeded should be sorted: Chapter 1, then Chapter 2, then Chapter 3
    val mathNotes = repo.getNotesForCourse("MATH_101")
    assertTrue("Should have at least 3 math notes", mathNotes.size >= 3)
    assertEquals(1, mathNotes[0].chapterNumber)
    assertEquals(2, mathNotes[1].chapterNumber)
    assertEquals(3, mathNotes[2].chapterNumber)

    // 2. Admin inserts notes out of order: inserts Chapter 5 first, then Chapter 1, then Chapter 4
    val noteCh5 = com.example.data.local.model.NoteEntity(
      id = "TEST_N_5",
      courseId = "TEST_SORT_101",
      topicId = "T_1",
      title = "Chapter 5: Advanced Topics",
      summary = "Chapter 5 summary",
      contentMarkdown = "Chapter 5 content",
      chapterNumber = 5
    )
    val noteCh1 = com.example.data.local.model.NoteEntity(
      id = "TEST_N_1",
      courseId = "TEST_SORT_101",
      topicId = "T_1",
      title = "Chapter 1: Intro",
      summary = "Chapter 1 summary",
      contentMarkdown = "Chapter 1 content",
      chapterNumber = 1
    )
    val noteCh4 = com.example.data.local.model.NoteEntity(
      id = "TEST_N_4",
      courseId = "TEST_SORT_101",
      topicId = "T_1",
      title = "Chapter 4: Intermediate",
      summary = "Chapter 4 summary",
      contentMarkdown = "Chapter 4 content",
      chapterNumber = 4
    )

    repo.saveNote(noteCh5)
    repo.saveNote(noteCh1)
    repo.saveNote(noteCh4)

    val sortedNotes = repo.getNotesForCourse("TEST_SORT_101")
    assertEquals(3, sortedNotes.size)
    assertEquals("First note must be Chapter 1", 1, sortedNotes[0].chapterNumber)
    assertEquals("Second note must be Chapter 4", 4, sortedNotes[1].chapterNumber)
    assertEquals("Third note must be Chapter 5", 5, sortedNotes[2].chapterNumber)

    db.close()
  }

  @Test
  fun `verify room v4 to v5 migration preserves existing courses and notes`(): Unit = kotlinx.coroutines.runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val dbFile = context.getDatabasePath("test_migration_v4_to_v5.db")
    if (dbFile.exists()) dbFile.delete()
    dbFile.parentFile?.mkdirs()

    val rawDb = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(dbFile, null)
    rawDb.execSQL("CREATE TABLE IF NOT EXISTS `users` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `email` TEXT NOT NULL, `password` TEXT NOT NULL, `studentId` TEXT NOT NULL, `department` TEXT NOT NULL, `role` TEXT NOT NULL, `avatarUrl` TEXT NOT NULL, `streakDays` INTEGER NOT NULL, `lastStudyDate` TEXT NOT NULL, `questionsAnsweredCount` INTEGER NOT NULL, `correctAnswersCount` INTEGER NOT NULL, `isNotificationsEnabled` INTEGER NOT NULL, `studyGoalMinutesPerDay` INTEGER NOT NULL, `isPremium` INTEGER NOT NULL, `activationCode` TEXT, `activatedAt` INTEGER, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
    rawDb.execSQL("CREATE TABLE IF NOT EXISTS `courses` (`id` TEXT NOT NULL, `code` TEXT NOT NULL, `title` TEXT NOT NULL, `description` TEXT NOT NULL, `category` TEXT NOT NULL, `iconName` TEXT NOT NULL, `totalQuestions` INTEGER NOT NULL, `totalNotes` INTEGER NOT NULL, `isPublished` INTEGER NOT NULL, `orderIndex` INTEGER NOT NULL, PRIMARY KEY(`id`))")
    rawDb.execSQL("CREATE TABLE IF NOT EXISTS `topics` (`id` TEXT NOT NULL, `courseId` TEXT NOT NULL, `title` TEXT NOT NULL, `description` TEXT NOT NULL, `orderIndex` INTEGER NOT NULL, PRIMARY KEY(`id`))")
    rawDb.execSQL("CREATE TABLE IF NOT EXISTS `questions` (`id` TEXT NOT NULL, `courseId` TEXT NOT NULL, `topicId` TEXT NOT NULL, `questionText` TEXT NOT NULL, `optionA` TEXT NOT NULL, `optionB` TEXT NOT NULL, `optionC` TEXT NOT NULL, `optionD` TEXT NOT NULL, `correctAnswer` TEXT NOT NULL, `explanationGeneral` TEXT NOT NULL, `explanationA` TEXT NOT NULL, `explanationB` TEXT NOT NULL, `explanationC` TEXT NOT NULL, `explanationD` TEXT NOT NULL, `difficulty` TEXT NOT NULL, `isPastExam` INTEGER NOT NULL, `examYear` TEXT, `examType` TEXT, `isVerified` INTEGER NOT NULL, `isPublished` INTEGER NOT NULL, PRIMARY KEY(`id`))")
    // v4 notes table without chapterNumber column
    rawDb.execSQL("CREATE TABLE IF NOT EXISTS `notes` (`id` TEXT NOT NULL, `courseId` TEXT NOT NULL, `topicId` TEXT NOT NULL, `title` TEXT NOT NULL, `summary` TEXT NOT NULL, `contentMarkdown` TEXT NOT NULL, `keyFormulas` TEXT NOT NULL, `readTimeMinutes` INTEGER NOT NULL, `isPublished` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
    rawDb.execSQL("CREATE TABLE IF NOT EXISTS `past_exams` (`id` TEXT NOT NULL, `courseId` TEXT NOT NULL, `university` TEXT NOT NULL, `academicYear` TEXT NOT NULL, `semester` TEXT NOT NULL, `examType` TEXT NOT NULL, `title` TEXT NOT NULL, `instructions` TEXT NOT NULL, `totalQuestions` INTEGER NOT NULL, `durationMinutes` INTEGER NOT NULL, `isDigitized` INTEGER NOT NULL, `isVerified` INTEGER NOT NULL, `documentSummary` TEXT NOT NULL, `isPublished` INTEGER NOT NULL, PRIMARY KEY(`id`))")
    rawDb.execSQL("CREATE TABLE IF NOT EXISTS `quiz_attempts` (`id` TEXT NOT NULL, `userId` TEXT NOT NULL, `courseId` TEXT NOT NULL, `courseTitle` TEXT NOT NULL, `topicId` TEXT, `topicTitle` TEXT, `examId` TEXT, `isExamMode` INTEGER NOT NULL, `totalQuestions` INTEGER NOT NULL, `correctCount` INTEGER NOT NULL, `incorrectCount` INTEGER NOT NULL, `scorePercent` INTEGER NOT NULL, `timeSpentSeconds` INTEGER NOT NULL, `timestamp` INTEGER NOT NULL, `answersJson` TEXT NOT NULL, PRIMARY KEY(`id`))")
    rawDb.execSQL("CREATE TABLE IF NOT EXISTS `bookmarks` (`id` TEXT NOT NULL, `userId` TEXT NOT NULL, `itemType` TEXT NOT NULL, `itemId` TEXT NOT NULL, `courseId` TEXT NOT NULL, `courseTitle` TEXT NOT NULL, `title` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, PRIMARY KEY(`id`))")
    rawDb.execSQL("CREATE TABLE IF NOT EXISTS `announcements` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `message` TEXT NOT NULL, `category` TEXT NOT NULL, `targetCourseId` TEXT, `targetCourseTitle` TEXT, `isUrgent` INTEGER NOT NULL, `isPublished` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
    rawDb.execSQL("CREATE TABLE IF NOT EXISTS `user_preferences` (`key` TEXT NOT NULL, `value` TEXT NOT NULL, PRIMARY KEY(`key`))")
    rawDb.execSQL("CREATE TABLE IF NOT EXISTS `access_codes` (`code` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `expiresAt` INTEGER NOT NULL, `createdByAdminId` TEXT NOT NULL, `isRedeemed` INTEGER NOT NULL, `redeemedByUserId` TEXT, `redeemedByEmail` TEXT, `redeemedAt` INTEGER, `note` TEXT NOT NULL, PRIMARY KEY(`code`))")

    rawDb.execSQL("INSERT INTO `courses` VALUES ('CUSTOM_ECON_101', 'ECON 101', 'Applied Economics', 'Custom added course', 'Social Sciences', 'school', 1, 1, 1, 99)")
    rawDb.execSQL("INSERT INTO `notes` VALUES ('CUSTOM_NOTE_1', 'CUSTOM_ECON_101', 'T_GEN', 'Supply and Demand Notes', 'Core microeconomics summary', 'Detailed lecture notes added before update', 'Qd = a - bP', 6, 1, 1700000000000)")
    rawDb.version = 4
    rawDb.close()

    val upgradedDb = androidx.room.Room.databaseBuilder(
      context,
      com.example.data.local.AppDatabase::class.java,
      "test_migration_v4_to_v5.db"
    )
      .addMigrations(
        com.example.data.local.AppDatabase.MIGRATION_1_5,
        com.example.data.local.AppDatabase.MIGRATION_2_5,
        com.example.data.local.AppDatabase.MIGRATION_3_5,
        com.example.data.local.AppDatabase.MIGRATION_4_5
      )
      .allowMainThreadQueries()
      .build()

    val preservedCourse = upgradedDb.courseDao().getCourseById("CUSTOM_ECON_101")
    assertNotNull("User-added course must survive v4->v5 upgrade", preservedCourse)
    assertEquals("Applied Economics", preservedCourse?.title)

    val preservedNote = upgradedDb.noteDao().getNoteById("CUSTOM_NOTE_1")
    assertNotNull("User-added note must survive v4->v5 upgrade", preservedNote)
    assertEquals("Supply and Demand Notes", preservedNote?.title)
    assertEquals(1, preservedNote?.chapterNumber)

    upgradedDb.close()
    dbFile.delete()
    Unit
  }

  @Test
  fun `verify signOut wipes sensitive local tables while preserving offline curriculum`() = kotlinx.coroutines.runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db = androidx.room.Room.inMemoryDatabaseBuilder(context, com.example.data.local.AppDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    com.example.data.local.AppDatabase.populateDatabase(db)
    val repo = com.example.data.repository.TtsRepository(db)
    repo.initialize()

    // Seed user-specific and admin-specific records in Room
    repo.syncFirebaseUser(
      uid = "admin_session_uid",
      email = "abebewottee@gmail.com",
      name = "Admin User",
      role = "ADMIN",
      isPremium = true,
      isEmailVerifiedOverride = true
    )
    db.accessCodeDao().insertAccessCode(
      com.example.data.local.model.AccessCodeEntity(
        code = "SEC123",
        createdAt = System.currentTimeMillis(),
        expiresAt = System.currentTimeMillis() + 60_000L,
        createdByAdminId = "admin_session_uid",
        isRedeemed = false,
        note = "Test Vault Key"
      )
    )
    repo.recordQuizAttempt(
      com.example.data.local.model.QuizAttemptEntity(
        id = "att_wipe_1",
        userId = "admin_session_uid",
        courseId = "MATH_101",
        courseTitle = "Calculus I",
        topicId = "T_1",
        topicTitle = "Limits",
        examId = null,
        isExamMode = false,
        totalQuestions = 5,
        correctCount = 5,
        incorrectCount = 0,
        scorePercent = 100,
        timeSpentSeconds = 45,
        answersJson = ""
      )
    )
    repo.toggleBookmark("admin_session_uid", "NOTE", "note_1", "MATH_101", "Calculus I", "Limits")

    assertTrue(db.userDao().getAllUsers().isNotEmpty())
    assertTrue(db.accessCodeDao().getAllAccessCodes().isNotEmpty())
    assertTrue(db.quizAttemptDao().getAttemptsForUser("admin_session_uid").isNotEmpty())

    // Sign out must wipe sensitive account/admin/progress tables while preserving offline curriculum
    repo.signOut()

    org.junit.Assert.assertNull(repo.currentUser.value)
    assertTrue("All cached users must be wiped on sign-out", db.userDao().getAllUsers().isEmpty())
    assertTrue("All cached access codes must be wiped on sign-out", db.accessCodeDao().getAllAccessCodes().isEmpty())
    assertTrue("All quiz attempts must be wiped on sign-out", db.quizAttemptDao().getAttemptsForUser("admin_session_uid").isEmpty())
    assertEquals(0, db.bookmarkDao().isBookmarked("admin_session_uid", "note_1"))
    assertTrue("Offline curriculum courses must remain available", db.courseDao().getCount() > 0)

    db.close()
  }

  @Test
  fun `verify SecurityUtils redacts emails and search escapes SQL wildcards while filtering unpublished content`() = kotlinx.coroutines.runBlocking {
    assertEquals("a***@gmail.com", com.example.util.SecurityUtils.redactEmail("abebewottee@gmail.com"))
    assertEquals("none", com.example.util.SecurityUtils.redactEmail(""))
    assertEquals("***", com.example.util.SecurityUtils.redactEmail("not-an-email"))
    assertEquals("100\\%\\_score\\\\path", com.example.util.SecurityUtils.escapeSqlLikeQuery("100%_score\\path"))

    val context = ApplicationProvider.getApplicationContext<Context>()
    val db = androidx.room.Room.inMemoryDatabaseBuilder(context, com.example.data.local.AppDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    val repo = com.example.data.repository.TtsRepository(db)

    repo.saveNote(
      com.example.data.local.model.NoteEntity(
        id = "NOTE_PUB_1",
        courseId = "MATH_101",
        topicId = "T_1",
        title = "Published 100% Algebra Guide",
        summary = "Public algebra note",
        contentMarkdown = "Public content",
        isPublished = true
      )
    )
    repo.saveNote(
      com.example.data.local.model.NoteEntity(
        id = "NOTE_DRAFT_1",
        courseId = "MATH_101",
        topicId = "T_1",
        title = "Draft Secret Exam Answers",
        summary = "Unpublished draft",
        contentMarkdown = "Hidden draft content",
        isPublished = false
      )
    )

    // Wildcard '%' must not match all notes, and unpublished drafts must not be returned
    val wildcardMatches = repo.searchNotes("%")
    assertEquals(1, wildcardMatches.size)
    assertEquals("NOTE_PUB_1", wildcardMatches[0].id)

    val draftMatches = repo.searchNotes("Draft Secret")
    assertTrue("Unpublished draft notes must be excluded from student search", draftMatches.isEmpty())

    db.close()
  }

  @Test
  fun `verify redeemAccessCode enforces format validation and brute-force cooldown`() = kotlinx.coroutines.runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db = androidx.room.Room.inMemoryDatabaseBuilder(context, com.example.data.local.AppDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    val repo = com.example.data.repository.TtsRepository(db)

    // 5 malformed attempts should trigger the 60s brute-force cooldown
    repeat(5) { idx ->
      val res = repo.redeemAccessCode("stu_1", "stu_1@tts.edu", "BAD!$idx")
      assertTrue("Malformed code attempt #$idx must fail", res.isFailure)
      assertTrue(
        "Malformed code must return format error",
        res.exceptionOrNull()?.message?.contains("6 characters", ignoreCase = true) == true
      )
    }

    // 6th attempt even with valid format must be blocked by cooldown
    val throttled = repo.redeemAccessCode("stu_1", "stu_1@tts.edu", "PASS99")
    assertTrue("6th attempt must be blocked by cooldown", throttled.isFailure)
    assertTrue(
      "Error must indicate too many invalid attempts",
      throttled.exceptionOrNull()?.message?.contains("Too many invalid", ignoreCase = true) == true
    )

    // Signing out resets throttle cleanly for next user
    repo.signOut()
    val afterSignOut = repo.redeemAccessCode("stu_2", "stu_2@tts.edu", "PASS99")
    assertTrue(
      "After sign-out, cooldown resets and checks network connectivity",
      afterSignOut.exceptionOrNull()?.message?.contains("internet", ignoreCase = true) == true
    )

    db.close()
  }

  @Test
  fun `verify Ethiopian 4_0 GPA calculator computes weighted semester GPA and standing accurately`() {
    assertEquals(4.0, com.example.ui.screens.EthiopianGpaScale.gradeToPoints("A+"), 0.001)
    assertEquals(3.75, com.example.ui.screens.EthiopianGpaScale.gradeToPoints("A-"), 0.001)
    assertEquals(3.5, com.example.ui.screens.EthiopianGpaScale.gradeToPoints("B+"), 0.001)
    assertEquals(1.75, com.example.ui.screens.EthiopianGpaScale.gradeToPoints("C-"), 0.001)
    assertEquals(0.0, com.example.ui.screens.EthiopianGpaScale.gradeToPoints("F"), 0.001)

    val entries = listOf(
      com.example.ui.screens.GpaCourseEntry("1", "MATH 101", 4, "A"),   // 4 * 4.0 = 16.0
      com.example.ui.screens.GpaCourseEntry("2", "PHYS 101", 3, "B+"),  // 3 * 3.5 = 10.5
      com.example.ui.screens.GpaCourseEntry("3", "CHEM 101", 3, "A-")   // 3 * 3.75 = 11.25
    )
    // Total = 37.75 / 10 = 3.775
    val gpa = com.example.ui.screens.EthiopianGpaScale.calculateSemesterGpa(entries)
    assertEquals(3.775, gpa, 0.001)
    assertEquals("Very Great Distinction", com.example.ui.screens.EthiopianGpaScale.standingLabel(gpa))
    assertEquals("Great Distinction", com.example.ui.screens.EthiopianGpaScale.standingLabel(3.6))
    assertEquals("Good Academic Standing", com.example.ui.screens.EthiopianGpaScale.standingLabel(2.8))
    assertEquals("Academic Warning", com.example.ui.screens.EthiopianGpaScale.standingLabel(1.8))
    assertEquals("Academic Probation Risk", com.example.ui.screens.EthiopianGpaScale.standingLabel(1.2))
  }

  @Test
  fun `verify getOfflineCacheStats reports real bookmark count and TtsRepository normalizes IDs consistently`() = kotlinx.coroutines.runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db = androidx.room.Room.inMemoryDatabaseBuilder(context, com.example.data.local.AppDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    val repo = com.example.data.repository.TtsRepository(db)

    // 1. Bookmark count starts at 0, increments when added, decrements when toggled off or deleted
    assertEquals(0, repo.getOfflineCacheStats("stu_bm_1").cachedBookmarksCount)

    val added1 = repo.toggleBookmark("stu_bm_1", "NOTE", "NOTE_1", "MATH_101", "Calculus I", "Limits")
    assertTrue("First toggle should bookmark item", added1)
    assertEquals(1, repo.getOfflineCacheStats("stu_bm_1").cachedBookmarksCount)

    val added2 = repo.toggleBookmark("stu_bm_1", "QUESTION", "Q_1", "MATH_101", "Calculus I", "Derivative")
    assertTrue("Second toggle should bookmark item", added2)
    assertEquals(2, repo.getOfflineCacheStats("stu_bm_1").cachedBookmarksCount)

    val removed1 = repo.toggleBookmark("stu_bm_1", "NOTE", "NOTE_1", "MATH_101", "Calculus I", "Limits")
    org.junit.Assert.assertFalse("Toggling existing bookmark should remove it", removed1)
    assertEquals(1, repo.getOfflineCacheStats("stu_bm_1").cachedBookmarksCount)

    // 2. Slash/whitespace IDs are normalized identically to FirestoreRepository.normalizeDocId
    val rawCourse = com.example.data.local.model.CourseEntity(
      id = " MATH / 101 ",
      code = "MATH 101",
      title = "Normalized Calculus",
      description = "Normalized ID test",
      category = "STEM",
      iconName = "calculate"
    )
    repo.saveCourse(rawCourse)
    val expectedCourseId = com.example.data.firestore.FirestoreRepository.normalizeDocId(" MATH / 101 ", "C")
    assertEquals("MATH _ 101", expectedCourseId)
    val loadedCourse = repo.getCourseById(expectedCourseId)
    assertNotNull("Saved course must be stored under normalized ID", loadedCourse)

    val rawNote = com.example.data.local.model.NoteEntity(
      id = " NOTE / 1 ",
      courseId = " MATH / 101 ",
      topicId = " T / 1 ",
      title = "Normalized Note",
      summary = "Summary",
      contentMarkdown = "Markdown"
    )
    repo.saveNote(rawNote)
    val expectedNoteId = com.example.data.firestore.FirestoreRepository.normalizeDocId(" NOTE / 1 ", "NOTE")
    assertNotNull("Saved note must be stored under normalized ID", repo.getNoteById(expectedNoteId))
    assertEquals(1, repo.getCourseById(expectedCourseId)?.totalNotes)

    // Delete via raw unnormalized ID cleanly removes normalized rows too
    repo.deleteCourse(" MATH / 101 ")
    org.junit.Assert.assertNull(repo.getCourseById(expectedCourseId))
    org.junit.Assert.assertNull(repo.getNoteById(expectedNoteId))

    db.close()
  }
}
