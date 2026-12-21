package com.example.data.repository

import android.util.Log
import com.example.data.firestore.FirestoreRepository
import com.example.data.firestore.model.*
import com.example.data.local.AppDatabase
import com.example.data.local.SeedData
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
import com.example.data.local.model.UserPreferenceEntity
import com.example.util.NetworkConnectivityObserver
import com.example.util.SecurityUtils
import com.google.firebase.auth.FirebaseAuth
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.security.SecureRandom
import java.util.UUID

data class WeakTopicSummary(
  val topicId: String,
  val topicTitle: String,
  val courseId: String,
  val courseTitle: String,
  val accuracyPercent: Int,
  val questionsAttempted: Int
)

data class OfflineCacheStats(
  val cachedCoursesCount: Int,
  val cachedTopicsCount: Int,
  val cachedQuestionsCount: Int,
  val cachedNotesCount: Int,
  val cachedPastExamsCount: Int,
  val cachedQuizAttemptsCount: Int,
  val cachedBookmarksCount: Int,
  val isOfflineReady: Boolean = true,
  val lastCacheVerifiedAt: Long = System.currentTimeMillis()
)

data class CloudSyncReport(
  val coursesCount: Int = 0,
  val topicsCount: Int = 0,
  val questionsCount: Int = 0,
  val notesCount: Int = 0,
  val pastExamsCount: Int = 0,
  val announcementsCount: Int = 0,
  val errors: List<String> = emptyList(),
  val isAuthenticated: Boolean = true
)

class TtsRepository(
  private val database: AppDatabase,
  val connectivityObserver: NetworkConnectivityObserver? = null,
  var firestoreRepository: FirestoreRepository? = null
) {

  fun isNetworkConnected(): Boolean = connectivityObserver?.isCurrentlyConnected() ?: false

  private val userDao = database.userDao()
  private val courseDao = database.courseDao()
  private val topicDao = database.topicDao()
  private val questionDao = database.questionDao()
  private val noteDao = database.noteDao()
  private val pastExamDao = database.pastExamDao()
  private val quizAttemptDao = database.quizAttemptDao()
  private val bookmarkDao = database.bookmarkDao()
  private val announcementDao = database.announcementDao()
  private val accessCodeDao = database.accessCodeDao()
  private val prefDao = database.userPreferenceDao()

  private val _currentUser = MutableStateFlow<UserEntity?>(null)
  val currentUser = _currentUser.asStateFlow()

  private val _appTheme = MutableStateFlow("SYSTEM")
  val appTheme = _appTheme.asStateFlow()

  private val _isDeviceUnlocked = MutableStateFlow(false)
  val isDeviceUnlocked: StateFlow<Boolean> = _isDeviceUnlocked.asStateFlow()

  private val secureRandom = SecureRandom()
  private val redemptionLock = Any()
  private val syncMutex = Mutex()
  private var failedRedemptionCount = 0
  private var redemptionCooldownUntilMs = 0L

  companion object {
    private const val MAX_FAILED_REDEMPTIONS = 5
    private const val REDEMPTION_COOLDOWN_MS = 60_000L
    private const val PREF_CLOUD_CURRICULUM_SYNCED = "cloud_curriculum_synced"
    private val ACCESS_CODE_PATTERN = Regex("^[A-Z0-9_-]{6}$")
  }

  private fun currentFirebaseUser(): com.google.firebase.auth.FirebaseUser? = try {
    FirebaseAuth.getInstance().currentUser
  } catch (_: Exception) {
    null
  }

  suspend fun initialize() = withContext(Dispatchers.IO) {
    // Check if initial seed is needed (e.g. fresh installation)
    val courseCount = courseDao.getCount()
    if (courseCount == 0) {
      AppDatabase.populateDatabase(database)
    } else {
      if (questionDao.getCount() == 0) {
        questionDao.insertQuestions(SeedData.getQuestions())
      }
      if (noteDao.getCount() == 0) {
        noteDao.insertNotes(SeedData.getNotes())
      }
      if (pastExamDao.getCount() == 0) {
        pastExamDao.insertPastExams(SeedData.getPastExams())
      }
    }

    val fbUid = currentFirebaseUser()?.uid

    // Purge any legacy unauthenticated mock/seeded accounts from local storage
    listOf("student_1", "student_2", "admin_1", "admin_abebe").forEach { legacyId ->
      if (legacyId != fbUid) {
        userDao.deleteUserById(legacyId)
      }
    }

    // Invalidate local device bypass flag so all unlocks strictly rely on server verification
    prefDao.setPreference(UserPreferenceEntity("device_academic_materials_unlocked", "false"))
    _isDeviceUnlocked.value = false

    val user = if (!fbUid.isNullOrBlank()) userDao.getUserById(fbUid) else null
    val effectiveUser = if (user != null) {
      user.copy(isPremium = isAdminRole(user.role) || user.isPremium)
    } else {
      null
    }
    _currentUser.value = effectiveUser

    val theme = prefDao.getPreference("app_theme") ?: "SYSTEM"
    _appTheme.value = theme
  }

  fun isAdminRole(role: String?): Boolean {
    val clean = role?.trim()?.uppercase()
    return clean == "ADMIN" || clean == "SUPER_ADMIN"
  }

  fun isSystemAdminEmail(email: String): Boolean {
    val clean = email.trim()
    return clean.equals("spikenarrd@gmail.com", ignoreCase = true) ||
           clean.equals("abebewottee@gmail.com", ignoreCase = true)
  }

  suspend fun getUserById(userId: String): UserEntity? = withContext(Dispatchers.IO) {
    userDao.getUserById(userId)
  }

  suspend fun insertUserFromCloud(user: UserEntity) = withContext(Dispatchers.IO) {
    userDao.insertUser(user)
  }

  suspend fun updateUserFromCloud(user: UserEntity) = withContext(Dispatchers.IO) {
    userDao.updateUser(user)
  }

  suspend fun upsertAnnouncementsFromCloud(announcements: List<AnnouncementEntity>) = withContext(Dispatchers.IO) {
    announcementDao.insertAnnouncements(announcements)
  }

  suspend fun upsertCoursesFromCloud(courses: List<CourseEntity>) = withContext(Dispatchers.IO) {
    courseDao.insertCourses(courses)
  }

  suspend fun upsertQuestionsFromCloud(questions: List<QuestionEntity>) = withContext(Dispatchers.IO) {
    questionDao.insertQuestions(questions)
  }

  suspend fun upsertNotesFromCloud(notes: List<NoteEntity>) = withContext(Dispatchers.IO) {
    noteDao.insertNotes(notes)
  }

  suspend fun upsertPastExamsFromCloud(exams: List<PastExamEntity>) = withContext(Dispatchers.IO) {
    pastExamDao.insertPastExams(exams)
  }

  suspend fun upsertAccessCodesFromCloud(codes: List<AccessCodeEntity>) = withContext(Dispatchers.IO) {
    accessCodeDao.insertAccessCodes(codes)
  }

  private suspend fun isCloudCurriculumSynced(): Boolean {
    return prefDao.getPreference(PREF_CLOUD_CURRICULUM_SYNCED) == "true"
  }

  private suspend fun markCloudCurriculumSynced() {
    prefDao.setPreference(UserPreferenceEntity(PREF_CLOUD_CURRICULUM_SYNCED, "true"))
  }

  private suspend fun reconcileCoursesFromCloud(entities: List<CourseEntity>) {
    if (entities.isEmpty()) return
    database.withTransaction {
      courseDao.insertCourses(entities)
      val validCourseIds = entities.map { it.id }
      courseDao.deleteCoursesNotIn(validCourseIds)
      topicDao.deleteTopicsForCoursesNotIn(validCourseIds)
      questionDao.deleteQuestionsForCoursesNotIn(validCourseIds)
      noteDao.deleteNotesForCoursesNotIn(validCourseIds)
      pastExamDao.deletePastExamsForCoursesNotIn(validCourseIds)
      validCourseIds.forEach { courseDao.recalculateCounts(it) }
      markCloudCurriculumSynced()
    }
  }

  private suspend fun reconcileUserBookmarksFromCloud(userId: String, cloudBookmarks: List<FirestoreBookmark>) {
    database.withTransaction {
      if (cloudBookmarks.isNotEmpty()) {
        val entities = cloudBookmarks.map { it.toEntity(fallbackUserId = userId) }
        bookmarkDao.insertBookmarks(entities)
        bookmarkDao.deleteBookmarksNotInForUser(userId, entities.map { it.id })
      } else {
        bookmarkDao.deleteBookmarksForUser(userId)
      }
    }
  }

  private suspend fun reconcileUserQuizAttemptsFromCloud(userId: String, cloudAttempts: List<FirestoreQuizAttempt>) {
    if (cloudAttempts.isEmpty()) return
    database.withTransaction {
      val entities = cloudAttempts.map { it.toEntity(fallbackUserId = userId) }
      quizAttemptDao.insertAttempts(entities)
    }
  }

  private suspend fun <T> collectWithRetry(
    tag: String,
    flowProvider: () -> Flow<T>,
    onEmit: suspend (T) -> Unit
  ) {
    var backoffMs = 2_000L
    while (currentCoroutineContext().isActive && FirebaseAuth.getInstance().currentUser != null) {
      try {
        flowProvider().collect { value ->
          backoffMs = 2_000L
          onEmit(value)
        }
        delay(backoffMs)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w("TtsRepository", "Realtime stream '$tag' interrupted; retrying in ${backoffMs}ms", e)
        delay(backoffMs)
        backoffMs = (backoffMs * 2).coerceAtMost(15_000L)
      }
    }
  }

  fun startRealtimeCloudSync(scope: CoroutineScope) {
    val fs = firestoreRepository ?: return
    val auth = FirebaseAuth.getInstance()

    // Attach auto-recovering Firestore snapshot listeners while signed into Firebase Auth.
    // Key on (uid, isAdmin) so profile stat updates do not tear down active streams, while
    // server-side role promotions or revocations immediately reconfigure admin listeners.
    scope.launch(Dispatchers.IO) {
      currentUser
        .map { user -> user?.let { it.id to isAdminRole(it.role) } }
        .distinctUntilChanged()
        .collectLatest { sessionKey ->
          val signedInUid = sessionKey?.first
          val isAdminSession = sessionKey?.second == true
          if (signedInUid != null && auth.currentUser != null) {
            coroutineScope {
              // Real-time listener for the signed-in user's own profile so server-side role
              // promotions/revocations and access-pass activations propagate immediately.
              launch {
                collectWithRetry("self_profile", { fs.observeUserProfile(signedInUid) }) { cloudProfile ->
                  if (cloudProfile != null) {
                    val normalizedRole = when (cloudProfile.role.trim().uppercase()) {
                      "SUPER_ADMIN" -> "SUPER_ADMIN"
                      "ADMIN" -> "ADMIN"
                      else -> "STUDENT"
                    }
                    val isAdmin = isAdminRole(normalizedRole)
                    val isPrem = cloudProfile.isPremium || isAdmin
                    val existing = userDao.getUserById(signedInUid)
                    val cloudQ = cloudProfile.questionsAnsweredCount.toInt().coerceAtLeast(0)
                    val cloudC = cloudProfile.correctAnswersCount.toInt().coerceAtLeast(0)
                    val syncedEntity = if (existing == null) {
                      cloudProfile.toEntity().copy(role = normalizedRole, isPremium = isPrem)
                    } else {
                      existing.copy(
                        name = cloudProfile.name.ifBlank { existing.name },
                        email = cloudProfile.email.ifBlank { existing.email },
                        role = normalizedRole,
                        department = cloudProfile.department.ifBlank { existing.department },
                        studentId = cloudProfile.studentId.ifBlank { existing.studentId },
                        isPremium = isPrem,
                        activationCode = cloudProfile.activationCode.ifBlank { null },
                        questionsAnsweredCount = maxOf(existing.questionsAnsweredCount, cloudQ),
                        correctAnswersCount = maxOf(existing.correctAnswersCount, cloudC)
                      )
                    }
                    userDao.insertUser(syncedEntity)
                    if (_currentUser.value?.id == signedInUid) {
                      _currentUser.value = syncedEntity
                    }
                  }
                }
              }

              // Real-time listener for the signed-in user's quiz attempts
              launch {
                collectWithRetry("user_quiz_attempts", { fs.observeUserQuizAttempts(signedInUid) }) { cloudAttempts ->
                  reconcileUserQuizAttemptsFromCloud(signedInUid, cloudAttempts)
                }
              }

              // Real-time listener for the signed-in user's bookmarks
              launch {
                collectWithRetry("user_bookmarks", { fs.observeUserBookmarks(signedInUid) }) { cloudBookmarks ->
                  reconcileUserBookmarksFromCloud(signedInUid, cloudBookmarks)
                }
              }

              if (isAdminSession) {
                launch {
                  collectWithRetry("users", { fs.observeAllUsers() }) { cloudUsers ->
                    if (cloudUsers.isNotEmpty()) {
                      database.withTransaction {
                        cloudUsers.forEach { profile ->
                          val cleanId = if (profile.userId.isNotBlank()) profile.userId else profile.id
                          if (cleanId.isNotBlank()) {
                            val existing = userDao.getUserById(cleanId)
                            val normalizedRole = when (profile.role.trim().uppercase()) {
                              "SUPER_ADMIN" -> "SUPER_ADMIN"
                              "ADMIN" -> "ADMIN"
                              else -> "STUDENT"
                            }
                            val isAdmin = isAdminRole(normalizedRole)
                            val isPrem = profile.isPremium || isAdmin
                            val cloudQ = profile.questionsAnsweredCount.toInt().coerceAtLeast(0)
                            val cloudC = profile.correctAnswersCount.toInt().coerceAtLeast(0)
                            val currentUid = _currentUser.value?.id
                            if (existing == null) {
                              val entity = profile.toEntity().copy(isPremium = isPrem, role = normalizedRole)
                              userDao.insertUser(entity)
                              if (currentUid == cleanId) {
                                _currentUser.value = entity
                              }
                            } else {
                              val updated = existing.copy(
                                name = profile.name.ifBlank { existing.name },
                                email = profile.email.ifBlank { existing.email },
                                role = normalizedRole,
                                department = profile.department.ifBlank { existing.department },
                                studentId = profile.studentId.ifBlank { existing.studentId },
                                isPremium = isPrem,
                                activationCode = profile.activationCode.ifBlank { null },
                                questionsAnsweredCount = maxOf(existing.questionsAnsweredCount, cloudQ),
                                correctAnswersCount = maxOf(existing.correctAnswersCount, cloudC)
                              )
                              userDao.updateUser(updated)
                              if (currentUid == cleanId) {
                                _currentUser.value = updated
                              }
                            }
                          }
                        }
                      }
                    }
                  }
                }
                launch {
                  collectWithRetry("access_codes", { fs.observeAccessCodes() }) { cloudCodes ->
                    database.withTransaction {
                      if (cloudCodes.isNotEmpty()) {
                        val entities = cloudCodes.map { it.toEntity() }
                        accessCodeDao.insertAccessCodes(entities)
                        accessCodeDao.deleteAccessCodesNotIn(entities.map { it.code })
                      } else {
                        accessCodeDao.deleteAllAccessCodes()
                      }
                    }
                  }
                }
              }

            // Announcements stream
            launch {
              collectWithRetry("announcements", { fs.observeAnnouncements() }) { cloudAnnouncements ->
                database.withTransaction {
                  if (cloudAnnouncements.isNotEmpty()) {
                    val entities = cloudAnnouncements.map { it.toEntity() }
                    announcementDao.insertAnnouncements(entities)
                    announcementDao.deleteAnnouncementsNotIn(entities.map { it.id })
                  } else {
                    announcementDao.deleteAllAnnouncements()
                  }
                }
              }
            }

            // Courses stream
            launch {
              collectWithRetry("courses", { fs.observeCourses() }) { cloudCourses ->
                if (cloudCourses.isNotEmpty()) {
                  reconcileCoursesFromCloud(cloudCourses.map { it.toEntity() })
                }
              }
            }

            // Topics stream
            launch {
              collectWithRetry("topics", { fs.observeTopics() }) { cloudTopics ->
                if (cloudTopics.isNotEmpty()) {
                  markCloudCurriculumSynced()
                  val entities = cloudTopics.map { it.toEntity() }
                  database.withTransaction {
                    topicDao.insertTopics(entities)
                    topicDao.deleteTopicsNotIn(entities.map { it.id })
                  }
                } else if (isCloudCurriculumSynced()) {
                  topicDao.deleteAllTopics()
                }
              }
            }

            // Questions stream
            launch {
              collectWithRetry("questions", { fs.observeQuestions() }) { cloudQuestions ->
                if (cloudQuestions.isNotEmpty()) {
                  markCloudCurriculumSynced()
                  val entities = cloudQuestions.map { it.toEntity() }
                  database.withTransaction {
                    questionDao.insertQuestions(entities)
                    questionDao.deleteQuestionsNotIn(entities.map { it.id })
                    courseDao.getAllCourses().forEach { c ->
                      courseDao.recalculateCounts(c.id)
                    }
                  }
                } else if (isCloudCurriculumSynced()) {
                  database.withTransaction {
                    questionDao.deleteAllQuestions()
                    courseDao.getAllCourses().forEach { c ->
                      courseDao.recalculateCounts(c.id)
                    }
                  }
                }
              }
            }

            // Notes stream
            launch {
              collectWithRetry("notes", { fs.observeNotes() }) { cloudNotes ->
                if (cloudNotes.isNotEmpty()) {
                  markCloudCurriculumSynced()
                  val entities = cloudNotes.map { it.toEntity() }
                  database.withTransaction {
                    noteDao.insertNotes(entities)
                    noteDao.deleteNotesNotIn(entities.map { it.id })
                    courseDao.getAllCourses().forEach { c ->
                      courseDao.recalculateCounts(c.id)
                    }
                  }
                } else if (isCloudCurriculumSynced()) {
                  database.withTransaction {
                    noteDao.deleteAllNotes()
                    courseDao.getAllCourses().forEach { c ->
                      courseDao.recalculateCounts(c.id)
                    }
                  }
                }
              }
            }

            // Past exams stream
            launch {
              collectWithRetry("past_exams", { fs.observePastExams() }) { cloudExams ->
                if (cloudExams.isNotEmpty()) {
                  markCloudCurriculumSynced()
                  val entities = cloudExams.map { it.toEntity() }
                  database.withTransaction {
                    pastExamDao.insertPastExams(entities)
                    pastExamDao.deletePastExamsNotIn(entities.map { it.id })
                  }
                } else if (isCloudCurriculumSynced()) {
                  pastExamDao.deleteAllPastExams()
                }
              }
            }
          }
        }
      }
    }
  }

  suspend fun syncFromCloudNow(refreshSelfProfile: Boolean = true): CloudSyncReport = withContext(Dispatchers.IO) {
    syncMutex.withLock {
      val fs = firestoreRepository ?: return@withContext CloudSyncReport(
        isAuthenticated = false,
        errors = listOf("Cloud repository unavailable.")
      )
      val fbUser = FirebaseAuth.getInstance().currentUser ?: return@withContext CloudSyncReport(
        isAuthenticated = false,
        errors = listOf("Google sign-in session required to sync from cloud.")
      )

      // Refresh signed-in user's own cloud profile so role promotions/invites apply immediately
      if (refreshSelfProfile) {
        fs.getOrCreateUserProfile(
          userId = fbUser.uid,
          email = fbUser.email ?: (_currentUser.value?.email ?: ""),
          name = fbUser.displayName ?: (_currentUser.value?.name ?: "TTS Student")
        ).onSuccess { cloudSelf ->
          val isAdmin = isAdminRole(cloudSelf.role)
          val resolvedRole = when (cloudSelf.role.trim().uppercase()) {
            "SUPER_ADMIN" -> "SUPER_ADMIN"
            "ADMIN" -> "ADMIN"
            else -> "STUDENT"
          }
          val cloudQ = cloudSelf.questionsAnsweredCount.toInt().coerceAtLeast(0)
          val cloudC = cloudSelf.correctAnswersCount.toInt().coerceAtLeast(0)
          val existingSelf = userDao.getUserById(fbUser.uid)
          if (existingSelf != null) {
            val updatedSelf = existingSelf.copy(
              name = cloudSelf.name.ifBlank { existingSelf.name },
              email = cloudSelf.email.ifBlank { existingSelf.email },
              role = resolvedRole,
              isPremium = isAdmin || cloudSelf.isPremium,
              department = cloudSelf.department.ifBlank { existingSelf.department },
              studentId = cloudSelf.studentId.ifBlank { existingSelf.studentId },
              activationCode = cloudSelf.activationCode.ifBlank { null },
              questionsAnsweredCount = maxOf(existingSelf.questionsAnsweredCount, cloudQ),
              correctAnswersCount = maxOf(existingSelf.correctAnswersCount, cloudC)
            )
            userDao.updateUser(updatedSelf)
            if (_currentUser.value?.id == fbUser.uid) {
              _currentUser.value = updatedSelf
            }
          }
        }
      }

      val errors = mutableListOf<String>()
      var coursesCount = 0
      var topicsCount = 0
      var questionsCount = 0
      var notesCount = 0
      var pastExamsCount = 0
      var announcementsCount = 0

      // Sync Announcements
      fs.fetchLatestAnnouncements().onSuccess { announcements ->
        announcementsCount = announcements.size
        database.withTransaction {
          if (announcements.isNotEmpty()) {
            val entities = announcements.map { it.toEntity() }
            announcementDao.insertAnnouncements(entities)
            announcementDao.deleteAnnouncementsNotIn(entities.map { it.id })
          } else {
            announcementDao.deleteAllAnnouncements()
          }
        }
      }.onFailure { e ->
        Log.e("TtsRepository", "Announcements sync error", e)
        errors.add("Announcements: ${e.message ?: "sync failed"}")
      }

      // Sync Courses (reconcile local Room with authoritative cloud courses when non-empty)
      fs.fetchLatestCourses().onSuccess { courses ->
        coursesCount = courses.size
        if (courses.isNotEmpty()) {
          reconcileCoursesFromCloud(courses.map { it.toEntity() })
        }
      }.onFailure { e ->
        Log.e("TtsRepository", "Courses sync error", e)
        errors.add("Courses: ${e.message ?: "sync failed"}")
      }

      val cloudSynced = isCloudCurriculumSynced() || coursesCount > 0

      // Sync Sections / Topics
      fs.fetchLatestTopics().onSuccess { topics ->
        topicsCount = topics.size
        if (topics.isNotEmpty()) {
          markCloudCurriculumSynced()
          val entities = topics.map { it.toEntity() }
          database.withTransaction {
            topicDao.insertTopics(entities)
            topicDao.deleteTopicsNotIn(entities.map { it.id })
          }
        } else if (cloudSynced) {
          topicDao.deleteAllTopics()
        }
      }.onFailure { e ->
        Log.e("TtsRepository", "Topics sync error", e)
        errors.add("Topics: ${e.message ?: "sync failed"}")
      }

      // Sync Questions
      fs.fetchLatestQuestions().onSuccess { questions ->
        questionsCount = questions.size
        if (questions.isNotEmpty()) {
          markCloudCurriculumSynced()
          val entities = questions.map { it.toEntity() }
          database.withTransaction {
            questionDao.insertQuestions(entities)
            questionDao.deleteQuestionsNotIn(entities.map { it.id })
          }
        } else if (cloudSynced) {
          questionDao.deleteAllQuestions()
        }
      }.onFailure { e ->
        Log.e("TtsRepository", "Questions sync error", e)
        errors.add("Questions: ${e.message ?: "sync failed"}")
      }

      // Sync Revision Notes
      fs.fetchLatestNotes().onSuccess { notes ->
        notesCount = notes.size
        if (notes.isNotEmpty()) {
          markCloudCurriculumSynced()
          val entities = notes.map { it.toEntity() }
          database.withTransaction {
            noteDao.insertNotes(entities)
            noteDao.deleteNotesNotIn(entities.map { it.id })
          }
        } else if (cloudSynced) {
          noteDao.deleteAllNotes()
        }
      }.onFailure { e ->
        Log.e("TtsRepository", "Notes sync error", e)
        errors.add("Notes: ${e.message ?: "sync failed"}")
      }

      // Sync Past Exams
      fs.fetchLatestPastExams().onSuccess { exams ->
        pastExamsCount = exams.size
        if (exams.isNotEmpty()) {
          markCloudCurriculumSynced()
          val entities = exams.map { it.toEntity() }
          database.withTransaction {
            pastExamDao.insertPastExams(entities)
            pastExamDao.deletePastExamsNotIn(entities.map { it.id })
          }
        } else if (cloudSynced) {
          pastExamDao.deleteAllPastExams()
        }
      }.onFailure { e ->
        Log.e("TtsRepository", "Past exams sync error", e)
        errors.add("Past exams: ${e.message ?: "sync failed"}")
      }

      // Refresh note/question counters on all synced courses atomically
      database.withTransaction {
        courseDao.getAllCourses().forEach { c ->
          courseDao.recalculateCounts(c.id)
        }
      }

      // Sync signed-in student's quiz attempts and bookmarks
      fs.fetchLatestUserQuizAttempts(fbUser.uid).onSuccess { cloudAttempts ->
        reconcileUserQuizAttemptsFromCloud(fbUser.uid, cloudAttempts)
      }.onFailure { e ->
        Log.w("TtsRepository", "Quiz attempts sync error", e)
      }

      fs.fetchLatestUserBookmarks(fbUser.uid).onSuccess { cloudBookmarks ->
        reconcileUserBookmarksFromCloud(fbUser.uid, cloudBookmarks)
      }.onFailure { e ->
        Log.w("TtsRepository", "Bookmarks sync error", e)
      }

      // Sync Users & Roles (only for authenticated admins)
      if (FirebaseAuth.getInstance().currentUser != null && isAdminRole(_currentUser.value?.role)) {
        fs.fetchLatestUsers().onSuccess { users ->
          if (users.isNotEmpty()) {
            database.withTransaction {
              users.forEach { profile ->
                val cleanId = if (profile.userId.isNotBlank()) profile.userId else profile.id
                if (cleanId.isNotBlank()) {
                  val existing = userDao.getUserById(cleanId)
                  val isAdmin = isAdminRole(profile.role)
                  val normalizedRole = when (profile.role.trim().uppercase()) {
                    "SUPER_ADMIN" -> "SUPER_ADMIN"
                    "ADMIN" -> "ADMIN"
                    else -> "STUDENT"
                  }
                  val isPrem = profile.isPremium || isAdmin
                  val cloudQ = profile.questionsAnsweredCount.toInt().coerceAtLeast(0)
                  val cloudC = profile.correctAnswersCount.toInt().coerceAtLeast(0)
                  val currentUid = _currentUser.value?.id
                  if (existing == null) {
                    val entity = profile.toEntity().copy(isPremium = isPrem, role = normalizedRole)
                    userDao.insertUser(entity)
                    if (currentUid == cleanId) {
                      _currentUser.value = entity
                    }
                  } else {
                    val updated = existing.copy(
                      name = profile.name.ifBlank { existing.name },
                      email = profile.email.ifBlank { existing.email },
                      role = normalizedRole,
                      department = profile.department.ifBlank { existing.department },
                      studentId = profile.studentId.ifBlank { existing.studentId },
                      isPremium = isPrem,
                      activationCode = profile.activationCode.ifBlank { null },
                      questionsAnsweredCount = maxOf(existing.questionsAnsweredCount, cloudQ),
                      correctAnswersCount = maxOf(existing.correctAnswersCount, cloudC)
                    )
                    userDao.updateUser(updated)
                    if (currentUid == cleanId) {
                      _currentUser.value = updated
                    }
                  }
                }
              }
            }
          }
        }.onFailure { e ->
          Log.e("TtsRepository", "Users sync error", e)
        }
      }

      CloudSyncReport(
        coursesCount = coursesCount,
        topicsCount = topicsCount,
        questionsCount = questionsCount,
        notesCount = notesCount,
        pastExamsCount = pastExamsCount,
        announcementsCount = announcementsCount,
        errors = errors,
        isAuthenticated = true
      )
    }
  }

  suspend fun seedDatabaseToCloud(fs: FirestoreRepository) = withContext(Dispatchers.IO) {
    if (FirebaseAuth.getInstance().currentUser == null) {
      throw IllegalStateException("Google Sign-In required to publish curriculum data to cloud.")
    }
    try {
      val courses = courseDao.getAllCourses().ifEmpty { SeedData.getCourses() }
      courses.forEach { fs.saveCourse(it).getOrThrow() }

      val topics = topicDao.getAllTopics().ifEmpty { SeedData.getTopics() }
      topics.forEach { fs.saveTopic(it).getOrThrow() }

      val questions = questionDao.getAllQuestions().ifEmpty { SeedData.getQuestions() }
      questions.forEach { fs.saveQuestion(it).getOrThrow() }

      val notes = noteDao.getAllNotes().ifEmpty { SeedData.getNotes() }
      notes.forEach { fs.saveNote(it).getOrThrow() }

      val exams = pastExamDao.getAllPastExams().ifEmpty { SeedData.getPastExams() }
      exams.forEach { fs.savePastExam(it).getOrThrow() }

      val codes = accessCodeDao.getAllAccessCodes()
      codes.forEach { fs.saveAccessCode(it).getOrThrow() }

      val welcomeAnn = AnnouncementEntity(
        id = "ann_freshman_welcome",
        title = "Welcome to Freshman Year 2026/27",
        message = "All digitized past exams, practice quizzes, and lecture revision notes are officially available on TTS Academy. Prepare early for your midterm and final exams!",
        category = "ACADEMIC",
        isUrgent = false,
        isPublished = true
      )
      fs.saveAnnouncement(welcomeAnn).getOrThrow()
      markCloudCurriculumSynced()
    } catch (e: Exception) {
      Log.e("TtsRepository", "Error seeding database to cloud", e)
      throw e
    }
  }

  // --- Auth & Users ---
  fun getAllUsersFlow(): Flow<List<UserEntity>> = userDao.getAllUsersFlow()

  suspend fun setUserRole(userId: String, newRole: String): Result<Unit> = withContext(Dispatchers.IO) {
    val fbUser = currentFirebaseUser()
      ?: return@withContext Result.failure(IllegalStateException("Google Admin session required to change user roles."))
    val fs = firestoreRepository
      ?: return@withContext Result.failure(IllegalStateException("Cloud database service unavailable."))

    val isAdmin = isAdminRole(newRole)
    val normalizedRole = when (newRole.trim().uppercase()) {
      "SUPER_ADMIN" -> "SUPER_ADMIN"
      "ADMIN" -> "ADMIN"
      else -> "STUDENT"
    }
    if (userId == fbUser.uid && !isAdmin) {
      return@withContext Result.failure(IllegalStateException("You cannot remove your own administrator access."))
    }

    val user = userDao.getUserById(userId)
    if (user != null && isSystemAdminEmail(user.email) && !isAdmin) {
      return@withContext Result.failure(IllegalStateException("Primary system administrator accounts are protected and cannot be demoted."))
    }

    val cloudRes = fs.updateUserRole(userId, normalizedRole)
    if (cloudRes.isFailure) {
      return@withContext Result.failure(
        cloudRes.exceptionOrNull() ?: IllegalStateException("Failed to update user role in cloud database.")
      )
    }
    if (!isAdmin && user != null && user.email.isNotBlank()) {
      fs.deleteAdminInvite(user.email).onFailure { err ->
        Log.w("TtsRepository", "Failed to delete admin invite for ${user.email}", err)
      }
    } else if (isAdmin && user != null && user.email.isNotBlank()) {
      fs.saveAdminInvite(user.email, user.department).onFailure { err ->
        Log.w("TtsRepository", "Failed to save admin invite for ${user.email}", err)
      }
    }

    val updated = user?.copy(
      role = normalizedRole,
      isPremium = isAdmin || !user.activationCode.isNullOrBlank()
    )
    userDao.updateUserRole(userId, normalizedRole)
    if (updated != null) {
      userDao.updateUser(updated)
      if (_currentUser.value?.id == userId) {
        _currentUser.value = updated
      }
    }
    Result.success(Unit)
  }

  suspend fun createAdminAccount(
    name: String,
    email: String,
    password: String,
    department: String
  ): Result<UserEntity> = withContext(Dispatchers.IO) {
    currentFirebaseUser()
      ?: return@withContext Result.failure(IllegalStateException("Google Admin session required to authorize administrators."))
    val fs = firestoreRepository
      ?: return@withContext Result.failure(IllegalStateException("Cloud database service unavailable."))

    val cleanEmail = email.trim().lowercase()
    if (!android.util.Patterns.EMAIL_ADDRESS.matcher(cleanEmail).matches()) {
      return@withContext Result.failure(IllegalArgumentException("Please enter a valid email address."))
    }
    val cleanDept = department.trim().ifBlank { "Academic Directorate" }
    val cleanName = name.trim().ifBlank { cleanEmail.substringBefore("@") }

    // Check if user already exists in Firestore by email
    val existingCloud = fs.getUserByEmail(cleanEmail).getOrNull()
    if (existingCloud != null) {
      val cleanId = existingCloud.userId.ifBlank { existingCloud.id }
      fs.updateUserRole(cleanId, "ADMIN").getOrElse {
        return@withContext Result.failure(it)
      }
      val entity = existingCloud.toEntity().copy(
        role = "ADMIN",
        isPremium = true,
        department = cleanDept
      )
      userDao.insertUser(entity)
      if (_currentUser.value?.id == cleanId) {
        _currentUser.value = entity
      }
      return@withContext Result.success(entity)
    }

    // User hasn't signed in with Google yet -> store pre-authorized Admin Invite
    fs.saveAdminInvite(cleanEmail, cleanDept).getOrElse {
      return@withContext Result.failure(it)
    }

    val existingLocal = userDao.getUserByEmail(cleanEmail)
    if (existingLocal != null) {
      val updated = existingLocal.copy(role = "ADMIN", isPremium = true, department = cleanDept, password = "")
      userDao.updateUser(updated)
      return@withContext Result.success(updated)
    }

    val invitedAdmin = UserEntity(
      id = "invite_" + UUID.randomUUID().toString().replace("-", "").take(8),
      name = cleanName,
      email = cleanEmail,
      password = "",
      studentId = "ADM-INVITE",
      department = cleanDept,
      role = "ADMIN",
      avatarUrl = "avatar_admin",
      streakDays = 1,
      isPremium = true
    )
    userDao.insertUser(invitedAdmin)
    Result.success(invitedAdmin)
  }

  suspend fun promoteUserByEmail(email: String): Result<UserEntity> = withContext(Dispatchers.IO) {
    currentFirebaseUser()
      ?: return@withContext Result.failure(IllegalStateException("Google Admin session required to promote administrators."))
    val fs = firestoreRepository
      ?: return@withContext Result.failure(IllegalStateException("Cloud database service unavailable."))

    val cleanEmail = email.trim().lowercase()
    if (!android.util.Patterns.EMAIL_ADDRESS.matcher(cleanEmail).matches()) {
      return@withContext Result.failure(IllegalArgumentException("Please enter a valid email address."))
    }

    val cloudUser = fs.getUserByEmail(cleanEmail).getOrNull()
    if (cloudUser != null) {
      val cleanId = cloudUser.userId.ifBlank { cloudUser.id }
      fs.updateUserRole(cleanId, "ADMIN").getOrElse {
        return@withContext Result.failure(it)
      }
      val updated = cloudUser.toEntity().copy(role = "ADMIN", isPremium = true)
      userDao.insertUser(updated)
      if (_currentUser.value?.id == cleanId) {
        _currentUser.value = updated
      }
      return@withContext Result.success(updated)
    } else {
      fs.saveAdminInvite(cleanEmail, "University Administration").getOrElse {
        return@withContext Result.failure(it)
      }
    }

    val existing = userDao.getUserByEmail(cleanEmail)
    if (existing != null) {
      val updated = existing.copy(role = "ADMIN", isPremium = true, password = "")
      userDao.updateUser(updated)
      if (_currentUser.value?.id == existing.id) {
        _currentUser.value = updated
      }
      Result.success(updated)
    } else {
      createAdminAccount(
        name = cleanEmail.substringBefore("@").replace(".", " ").replaceFirstChar { it.uppercase() },
        email = cleanEmail,
        password = "",
        department = "University Administration"
      )
    }
  }

  suspend fun signOut() = withContext(Dispatchers.IO) {
    _currentUser.value = null
    prefDao.setPreference(UserPreferenceEntity("active_user_id", ""))
    _isDeviceUnlocked.value = false
    synchronized(redemptionLock) {
      failedRedemptionCount = 0
      redemptionCooldownUntilMs = 0L
    }
    // Wipe user-scoped and admin-scoped cached tables to prevent cross-account leakage on shared devices
    userDao.deleteAllUsers()
    accessCodeDao.deleteAllAccessCodes()
    quizAttemptDao.deleteAllAttempts()
    bookmarkDao.deleteAllBookmarks()
  }

  suspend fun syncFirebaseUser(
    uid: String,
    email: String,
    name: String,
    role: String = "STUDENT",
    department: String = "Computer Science",
    isPremium: Boolean = false,
    studentId: String = "",
    isEmailVerifiedOverride: Boolean? = null
  ): UserEntity = withContext(Dispatchers.IO) {
    val cleanEmail = email.trim()
    val fbUser = currentFirebaseUser()
    val emailVerified = isEmailVerifiedOverride ?: (fbUser?.isEmailVerified == true)
    val isVerifiedBootstrapped = emailVerified && isSystemAdminEmail(cleanEmail)
    val isAdminUser = isVerifiedBootstrapped || isAdminRole(role)
    val effectiveRole = when {
      role.trim().equals("SUPER_ADMIN", ignoreCase = true) -> "SUPER_ADMIN"
      isAdminUser -> "ADMIN"
      else -> "STUDENT"
    }
    val effectivePremium = isAdminUser || isPremium

    val existing = userDao.getUserById(uid)
    val user = if (existing != null) {
      val updated = existing.copy(
        name = name.ifBlank { existing.name },
        email = cleanEmail.ifBlank { existing.email },
        password = "",
        role = effectiveRole,
        department = department.ifBlank { existing.department },
        studentId = studentId.ifBlank { existing.studentId },
        isPremium = effectivePremium
      )
      userDao.updateUser(updated)
      updated
    } else {
      val newUser = UserEntity(
        id = uid,
        name = name.ifBlank { if (isAdminUser) "System Administrator" else "TTS Student" },
        email = cleanEmail.ifBlank { "student@ttsacademy.edu" },
        password = "",
        studentId = studentId.ifBlank { if (isAdminUser) "SYS-ADMIN-01" else "STU-" + uid.take(6).uppercase() },
        department = department.ifBlank { "General Freshman Studies" },
        role = effectiveRole,
        avatarUrl = if (isAdminUser) "avatar_admin" else "avatar_1",
        streakDays = 1,
        questionsAnsweredCount = 0,
        correctAnswersCount = 0,
        isPremium = effectivePremium
      )
      userDao.insertUser(newUser)
      newUser
    }
    _currentUser.value = user
    prefDao.setPreference(UserPreferenceEntity("active_user_id", user.id))
    user
  }

  suspend fun updateUserProfile(user: UserEntity) = withContext(Dispatchers.IO) {
    userDao.updateUser(user)
    if (_currentUser.value?.id == user.id) {
      _currentUser.value = user
    }
  }

  suspend fun updateStudentDepartmentAndGoal(userId: String, department: String, dailyGoalMinutes: Int) = withContext(Dispatchers.IO) {
    val cleanDept = department.trim().ifBlank { "General Freshman Studies" }
    userDao.updateUserDepartmentAndGoal(userId, cleanDept, dailyGoalMinutes)
    val updated = userDao.getUserById(userId)
    if (updated != null && _currentUser.value?.id == userId) {
      _currentUser.value = updated
    }
    val fbUser = currentFirebaseUser()
    val fs = firestoreRepository
    if (fs != null && fbUser != null && fbUser.uid == userId && (connectivityObserver == null || isNetworkConnected())) {
      fs.updateUserProfilePreferences(userId, cleanDept).onFailure { err ->
        Log.w("TtsRepository", "Failed to sync student department to cloud", err)
      }
    }
  }

  suspend fun setAppTheme(theme: String) = withContext(Dispatchers.IO) {
    _appTheme.value = theme
    prefDao.setPreference(UserPreferenceEntity("app_theme", theme))
  }

  // --- Courses & Topics ---
  fun getPublishedCoursesFlow(): Flow<List<CourseEntity>> = courseDao.getPublishedCoursesFlow()
  fun getAllCoursesFlow(): Flow<List<CourseEntity>> = courseDao.getAllCoursesFlow()

  suspend fun getCourseById(courseId: String): CourseEntity? = withContext(Dispatchers.IO) {
    courseDao.getCourseById(courseId)
  }

  fun getTopicsForCourseFlow(courseId: String): Flow<List<TopicEntity>> = topicDao.getTopicsForCourseFlow(courseId)
  suspend fun getTopicsForCourse(courseId: String): List<TopicEntity> = withContext(Dispatchers.IO) {
    topicDao.getTopicsForCourse(courseId)
  }

  suspend fun saveCourse(course: CourseEntity, isNewDocument: Boolean = false) = withContext(Dispatchers.IO) {
    val cleanId = FirestoreRepository.normalizeDocId(course.id, "C")
    val cleanCourse = course.copy(id = cleanId)
    firestoreRepository?.let { fs ->
      if (FirebaseAuth.getInstance().currentUser == null) {
        throw IllegalStateException("Google Administrator sign-in required to save courses to cloud.")
      }
      fs.saveCourse(cleanCourse, isNewDocument = isNewDocument).getOrElse { throw it }
    }
    database.withTransaction {
      courseDao.insertCourse(cleanCourse)
      courseDao.recalculateCounts(cleanCourse.id)
    }
  }

  suspend fun deleteCourse(courseId: String) = withContext(Dispatchers.IO) {
    val cleanCourseId = FirestoreRepository.normalizeDocId(courseId, "C")
    val courseTopics = topicDao.getTopicsForCourse(cleanCourseId)
    val courseQuestions = questionDao.getQuestionsForCourse(cleanCourseId)
    val courseNotes = noteDao.getNotesForCourse(cleanCourseId)
    val courseExams = pastExamDao.getPastExamsForCourse(cleanCourseId)
    firestoreRepository?.let { fs ->
      if (FirebaseAuth.getInstance().currentUser == null) {
        throw IllegalStateException("Google Administrator sign-in required to delete courses from cloud.")
      }
      fs.deleteCourse(cleanCourseId).getOrElse { throw it }
      courseTopics.forEach { topic ->
        fs.deleteTopic(FirestoreRepository.normalizeDocId(topic.id, "T")).onFailure { err ->
          Log.w("TtsRepository", "Failed to delete cloud topic ${topic.id}", err)
        }
      }
      courseQuestions.forEach { question ->
        fs.deleteQuestion(FirestoreRepository.normalizeDocId(question.id, "Q")).onFailure { err ->
          Log.w("TtsRepository", "Failed to delete cloud question ${question.id}", err)
        }
      }
      courseNotes.forEach { note ->
        fs.deleteNote(FirestoreRepository.normalizeDocId(note.id, "NOTE")).onFailure { err ->
          Log.w("TtsRepository", "Failed to delete cloud note ${note.id}", err)
        }
      }
      courseExams.forEach { exam ->
        fs.deletePastExam(FirestoreRepository.normalizeDocId(exam.id, "EXAM")).onFailure { err ->
          Log.w("TtsRepository", "Failed to delete cloud past exam ${exam.id}", err)
        }
      }
    }
    database.withTransaction {
      courseDao.deleteCourse(cleanCourseId)
      questionDao.deleteQuestionsForCourse(cleanCourseId)
      noteDao.deleteNotesForCourse(cleanCourseId)
      topicDao.deleteTopicsForCourse(cleanCourseId)
      pastExamDao.deletePastExamsForCourse(cleanCourseId)
      if (cleanCourseId != courseId) {
        courseDao.deleteCourse(courseId)
        questionDao.deleteQuestionsForCourse(courseId)
        noteDao.deleteNotesForCourse(courseId)
        topicDao.deleteTopicsForCourse(courseId)
        pastExamDao.deletePastExamsForCourse(courseId)
      }
    }
  }

  fun getAllTopicsFlow(): Flow<List<TopicEntity>> = topicDao.getAllTopicsFlow()

  suspend fun saveTopic(topic: TopicEntity, isNewDocument: Boolean = false) = withContext(Dispatchers.IO) {
    val cleanTopic = topic.copy(
      id = FirestoreRepository.normalizeDocId(topic.id, "T"),
      courseId = FirestoreRepository.normalizeDocId(topic.courseId, "C")
    )
    firestoreRepository?.let { fs ->
      if (FirebaseAuth.getInstance().currentUser == null) {
        throw IllegalStateException("Google Administrator sign-in required to save sections to cloud.")
      }
      fs.saveTopic(cleanTopic, isNewDocument = isNewDocument).getOrElse { throw it }
    }
    topicDao.insertTopic(cleanTopic)
  }

  suspend fun deleteTopic(topicId: String) = withContext(Dispatchers.IO) {
    val cleanId = FirestoreRepository.normalizeDocId(topicId, "T")
    firestoreRepository?.let { fs ->
      if (FirebaseAuth.getInstance().currentUser == null) {
        throw IllegalStateException("Google Administrator sign-in required to delete sections from cloud.")
      }
      fs.deleteTopic(cleanId).getOrElse { throw it }
    }
    topicDao.deleteTopic(cleanId)
    if (cleanId != topicId) {
      topicDao.deleteTopic(topicId)
    }
  }

  // --- Questions ---
  suspend fun getQuestionsForTopic(topicId: String): List<QuestionEntity> = withContext(Dispatchers.IO) {
    questionDao.getQuestionsForTopic(topicId)
  }

  suspend fun getQuestionsForCourse(courseId: String): List<QuestionEntity> = withContext(Dispatchers.IO) {
    questionDao.getQuestionsForCourse(courseId)
  }

  suspend fun getPastExamQuestionsForCourse(courseId: String): List<QuestionEntity> = withContext(Dispatchers.IO) {
    questionDao.getPastExamQuestionsForCourse(courseId)
  }

  suspend fun getQuestionsForExamYear(courseId: String, year: String): List<QuestionEntity> = withContext(Dispatchers.IO) {
    questionDao.getQuestionsForExamYear(courseId, year)
  }

  fun getAllQuestionsFlow(): Flow<List<QuestionEntity>> = questionDao.getAllQuestionsFlow()

  suspend fun searchQuestions(query: String): List<QuestionEntity> = withContext(Dispatchers.IO) {
    val safeQuery = SecurityUtils.escapeSqlLikeQuery(query)
    if (safeQuery.isEmpty()) return@withContext emptyList()
    questionDao.searchQuestions(safeQuery)
  }

  suspend fun saveQuestion(question: QuestionEntity, isNewDocument: Boolean = false) = withContext(Dispatchers.IO) {
    val cleanQuestion = question.copy(
      id = FirestoreRepository.normalizeDocId(question.id, "Q"),
      courseId = FirestoreRepository.normalizeDocId(question.courseId, "C"),
      topicId = FirestoreRepository.normalizeDocId(question.topicId.ifBlank { "T_GEN" }, "T")
    )
    firestoreRepository?.let { fs ->
      if (FirebaseAuth.getInstance().currentUser == null) {
        throw IllegalStateException("Google Administrator sign-in required to save questions to cloud.")
      }
      fs.saveQuestion(cleanQuestion, isNewDocument = isNewDocument).getOrElse { throw it }
    }
    database.withTransaction {
      questionDao.insertQuestion(cleanQuestion)
      courseDao.recalculateCounts(cleanQuestion.courseId)
    }
    firestoreRepository?.let { fs ->
      courseDao.getCourseById(cleanQuestion.courseId)?.let { updatedCourse ->
        fs.updateCourseCounts(updatedCourse.id, updatedCourse.totalQuestions, updatedCourse.totalNotes)
          .onFailure { err -> Log.w("TtsRepository", "Failed to update course question count in cloud", err) }
      }
    }
  }

  suspend fun deleteQuestion(questionId: String, courseId: String? = null) = withContext(Dispatchers.IO) {
    val cleanId = FirestoreRepository.normalizeDocId(questionId, "Q")
    firestoreRepository?.let { fs ->
      if (FirebaseAuth.getInstance().currentUser == null) {
        throw IllegalStateException("Google Administrator sign-in required to delete questions from cloud.")
      }
      fs.deleteQuestion(cleanId).getOrElse { throw it }
    }
    val q = if (courseId == null) questionDao.getQuestionById(cleanId) ?: questionDao.getQuestionById(questionId) else null
    val targetCourseId = courseId?.let { FirestoreRepository.normalizeDocId(it, "C") } ?: q?.courseId
    database.withTransaction {
      questionDao.deleteQuestion(cleanId)
      if (cleanId != questionId) {
        questionDao.deleteQuestion(questionId)
      }
      if (targetCourseId != null) {
        courseDao.recalculateCounts(targetCourseId)
      }
    }
    if (targetCourseId != null) {
      firestoreRepository?.let { fs ->
        courseDao.getCourseById(targetCourseId)?.let { updatedCourse ->
          fs.updateCourseCounts(updatedCourse.id, updatedCourse.totalQuestions, updatedCourse.totalNotes)
            .onFailure { err -> Log.w("TtsRepository", "Failed to sync course counts after question delete", err) }
        }
      }
    }
  }

  // --- Notes ---
  fun getNotesForCourseFlow(courseId: String): Flow<List<NoteEntity>> = noteDao.getNotesForCourseFlow(courseId)
  fun getAllPublishedNotesFlow(): Flow<List<NoteEntity>> = noteDao.getAllPublishedNotesFlow()
  fun getAllNotesFlow(): Flow<List<NoteEntity>> = noteDao.getAllNotesFlow()

  suspend fun getNoteById(id: String): NoteEntity? = withContext(Dispatchers.IO) {
    noteDao.getNoteById(id)
  }

  suspend fun getNotesForCourse(courseId: String): List<NoteEntity> = withContext(Dispatchers.IO) {
    noteDao.getNotesForCourse(courseId)
  }

  suspend fun searchNotes(query: String): List<NoteEntity> = withContext(Dispatchers.IO) {
    val safeQuery = SecurityUtils.escapeSqlLikeQuery(query)
    if (safeQuery.isEmpty()) return@withContext emptyList()
    noteDao.searchNotes(safeQuery)
  }

  suspend fun saveNote(note: NoteEntity, isNewDocument: Boolean = false) = withContext(Dispatchers.IO) {
    val cleanNote = note.copy(
      id = FirestoreRepository.normalizeDocId(note.id, "NOTE"),
      courseId = FirestoreRepository.normalizeDocId(note.courseId, "C"),
      topicId = FirestoreRepository.normalizeDocId(note.topicId.ifBlank { "T_GEN" }, "T")
    )
    firestoreRepository?.let { fs ->
      if (FirebaseAuth.getInstance().currentUser == null) {
        throw IllegalStateException("Google Administrator sign-in required to save notes to cloud.")
      }
      fs.saveNote(cleanNote, isNewDocument = isNewDocument).getOrElse { throw it }
    }
    database.withTransaction {
      noteDao.insertNote(cleanNote)
      courseDao.recalculateCounts(cleanNote.courseId)
    }
    firestoreRepository?.let { fs ->
      courseDao.getCourseById(cleanNote.courseId)?.let { updatedCourse ->
        fs.updateCourseCounts(updatedCourse.id, updatedCourse.totalQuestions, updatedCourse.totalNotes)
          .onFailure { err -> Log.w("TtsRepository", "Failed to update course note count in cloud", err) }
      }
    }
  }

  suspend fun deleteNote(noteId: String, courseId: String? = null) = withContext(Dispatchers.IO) {
    val cleanId = FirestoreRepository.normalizeDocId(noteId, "NOTE")
    firestoreRepository?.let { fs ->
      if (FirebaseAuth.getInstance().currentUser == null) {
        throw IllegalStateException("Google Administrator sign-in required to delete notes from cloud.")
      }
      fs.deleteNote(cleanId).getOrElse { throw it }
    }
    val n = if (courseId == null) noteDao.getNoteById(cleanId) ?: noteDao.getNoteById(noteId) else null
    val targetCourseId = courseId?.let { FirestoreRepository.normalizeDocId(it, "C") } ?: n?.courseId
    database.withTransaction {
      noteDao.deleteNote(cleanId)
      if (cleanId != noteId) {
        noteDao.deleteNote(noteId)
      }
      if (targetCourseId != null) {
        courseDao.recalculateCounts(targetCourseId)
      }
    }
    if (targetCourseId != null) {
      firestoreRepository?.let { fs ->
        courseDao.getCourseById(targetCourseId)?.let { updatedCourse ->
          fs.updateCourseCounts(updatedCourse.id, updatedCourse.totalQuestions, updatedCourse.totalNotes)
            .onFailure { err -> Log.w("TtsRepository", "Failed to sync course counts after note delete", err) }
        }
      }
    }
  }

  // --- Past Exams ---
  fun getPastExamsForCourseFlow(courseId: String): Flow<List<PastExamEntity>> = pastExamDao.getPastExamsForCourseFlow(courseId)
  fun getAllPastExamsFlow(): Flow<List<PastExamEntity>> = pastExamDao.getAllPastExamsFlow()
  fun getAllAdminPastExamsFlow(): Flow<List<PastExamEntity>> = pastExamDao.getAllAdminPastExamsFlow()

  suspend fun getPastExamById(id: String): PastExamEntity? = withContext(Dispatchers.IO) {
    pastExamDao.getPastExamById(id)
  }

  suspend fun savePastExam(exam: PastExamEntity, isNewDocument: Boolean = false) = withContext(Dispatchers.IO) {
    val cleanExam = exam.copy(
      id = FirestoreRepository.normalizeDocId(exam.id, "EXAM"),
      courseId = FirestoreRepository.normalizeDocId(exam.courseId, "C")
    )
    firestoreRepository?.let { fs ->
      if (FirebaseAuth.getInstance().currentUser == null) {
        throw IllegalStateException("Google Administrator sign-in required to save past exams to cloud.")
      }
      fs.savePastExam(cleanExam, isNewDocument = isNewDocument).getOrElse { throw it }
    }
    pastExamDao.insertPastExam(cleanExam)
  }

  suspend fun deletePastExam(examId: String) = withContext(Dispatchers.IO) {
    val cleanId = FirestoreRepository.normalizeDocId(examId, "EXAM")
    firestoreRepository?.let { fs ->
      if (FirebaseAuth.getInstance().currentUser == null) {
        throw IllegalStateException("Google Administrator sign-in required to delete past exams from cloud.")
      }
      fs.deletePastExam(cleanId).getOrElse { throw it }
    }
    pastExamDao.deletePastExam(cleanId)
    if (cleanId != examId) {
      pastExamDao.deletePastExam(examId)
    }
  }

  // --- Quiz Attempts & Analytics ---
  fun getAttemptsForUserFlow(userId: String): Flow<List<QuizAttemptEntity>> = quizAttemptDao.getAttemptsForUserFlow(userId)

  suspend fun recordQuizAttempt(attempt: QuizAttemptEntity) = withContext(Dispatchers.IO) {
    val cleanId = FirestoreRepository.normalizeDocId(attempt.id, "attempt")
    val cleanCourseId = FirestoreRepository.normalizeDocId(attempt.courseId.ifBlank { "GENERAL" }, "C")
    val cleanAttempt = attempt.copy(id = cleanId, courseId = cleanCourseId)
    database.withTransaction {
      quizAttemptDao.insertAttempt(cleanAttempt)
      userDao.incrementUserStats(cleanAttempt.userId, cleanAttempt.totalQuestions, cleanAttempt.correctCount)
    }
    val updatedUser = userDao.getUserById(cleanAttempt.userId)
    if (_currentUser.value?.id == cleanAttempt.userId) {
      _currentUser.value = updatedUser
    }
    // Persist full quiz attempt + live student statistics in cloud Firestore when authenticated & connected
    val fs = firestoreRepository
    val fbUser = currentFirebaseUser()
    if (fs != null && fbUser != null && fbUser.uid == cleanAttempt.userId && (connectivityObserver == null || isNetworkConnected())) {
      val fsAttempt = FirestoreQuizAttempt(
        id = cleanAttempt.id,
        userId = fbUser.uid,
        courseId = cleanAttempt.courseId,
        courseTitle = cleanAttempt.courseTitle,
        topicId = cleanAttempt.topicId ?: "",
        topicTitle = cleanAttempt.topicTitle ?: "",
        examId = cleanAttempt.examId ?: "",
        isExamMode = cleanAttempt.isExamMode,
        score = cleanAttempt.correctCount.toLong(),
        incorrectCount = cleanAttempt.incorrectCount.toLong(),
        totalQuestions = cleanAttempt.totalQuestions.toLong(),
        percentage = cleanAttempt.scorePercent.toLong(),
        timeSpentSeconds = cleanAttempt.timeSpentSeconds.toLong(),
        answersJson = cleanAttempt.answersJson
      )
      fs.recordQuizAttempt(fsAttempt).onFailure { err ->
        Log.e("TtsRepository", "Failed to sync quiz attempt to cloud", err)
      }
      fs.updateUserStats(cleanAttempt.userId, cleanAttempt.totalQuestions, cleanAttempt.correctCount).onFailure { err ->
        Log.e("TtsRepository", "Failed to sync user stats to cloud", err)
      }
    }
  }

  suspend fun getWeakTopics(userId: String): List<WeakTopicSummary> = withContext(Dispatchers.IO) {
    val attempts = quizAttemptDao.getAttemptsForUser(userId)
    val topicAttempts = attempts.filter { it.topicId != null }
    if (topicAttempts.isEmpty()) return@withContext emptyList()

    val topicMap = topicAttempts.groupBy { it.topicId!! }
    val topics = topicDao.getAllTopics().associateBy { it.id }
    val courses = courseDao.getAllCourses().associateBy { it.id }

    topicMap.mapNotNull { (topicId, list) ->
      val totalQ = list.sumOf { it.totalQuestions }
      val totalCorrect = list.sumOf { it.correctCount }
      val accuracy = if (totalQ > 0) (totalCorrect * 100) / totalQ else 100
      val topic = topics[topicId]
      val course = courses[topic?.courseId ?: ""]

      if (accuracy < 75 && topic != null) {
        WeakTopicSummary(
          topicId = topicId,
          topicTitle = topic.title,
          courseId = topic.courseId,
          courseTitle = course?.title ?: "Course",
          accuracyPercent = accuracy,
          questionsAttempted = totalQ
        )
      } else null
    }.sortedBy { it.accuracyPercent }
  }

  // --- Bookmarks ---
  fun getBookmarksForUserFlow(userId: String): Flow<List<BookmarkEntity>> = bookmarkDao.getBookmarksForUserFlow(userId)

  suspend fun isBookmarked(userId: String, itemId: String): Boolean = withContext(Dispatchers.IO) {
    val normalizedItemId = FirestoreRepository.normalizeDocId(itemId, "item")
    bookmarkDao.isBookmarked(userId, itemId) > 0 || bookmarkDao.isBookmarked(userId, normalizedItemId) > 0
  }

  suspend fun toggleBookmark(
    userId: String,
    itemType: String,
    itemId: String,
    courseId: String,
    courseTitle: String,
    title: String
  ): Boolean = withContext(Dispatchers.IO) {
    val cleanType = if (itemType.equals("NOTE", ignoreCase = true)) "NOTE" else "QUESTION"
    val normalizedItemId = FirestoreRepository.normalizeDocId(itemId, "item")
    val normalizedCourseId = FirestoreRepository.normalizeDocId(courseId.ifBlank { "GENERAL" }, "C")
    val existing = bookmarkDao.getBookmark(userId, normalizedItemId)
      ?: bookmarkDao.getBookmark(userId, itemId)
    val fs = firestoreRepository
    val fbUser = currentFirebaseUser()
    if (existing != null) {
      bookmarkDao.deleteBookmark(userId, existing.itemId)
      if (fs != null && fbUser != null && fbUser.uid == userId && (connectivityObserver == null || isNetworkConnected())) {
        fs.removeBookmark(existing.id).onFailure { err ->
          Log.w("TtsRepository", "Failed to remove bookmark ${existing.id} from cloud", err)
        }
      }
      false
    } else {
      val bookmarkId = "bm_" + UUID.randomUUID().toString().replace("-", "").take(12)
      val bookmark = BookmarkEntity(
        id = bookmarkId,
        userId = userId,
        itemType = cleanType,
        itemId = normalizedItemId,
        courseId = normalizedCourseId,
        courseTitle = courseTitle,
        title = title
      )
      bookmarkDao.insertBookmark(bookmark)
      if (fs != null && fbUser != null && fbUser.uid == userId && (connectivityObserver == null || isNetworkConnected())) {
        fs.addBookmark(
          FirestoreBookmark(
            id = bookmark.id,
            userId = fbUser.uid,
            itemType = cleanType,
            questionId = normalizedItemId,
            courseId = normalizedCourseId,
            courseTitle = courseTitle,
            topicId = "",
            title = title
          )
        ).onFailure { err ->
          Log.w("TtsRepository", "Failed to save bookmark ${bookmark.id} to cloud", err)
        }
      }
      true
    }
  }

  suspend fun deleteBookmark(id: String) = withContext(Dispatchers.IO) {
    val existing = bookmarkDao.getBookmarkById(id)
    bookmarkDao.deleteBookmarkById(id)
    val fs = firestoreRepository
    val fbUser = currentFirebaseUser()
    if (fs != null && fbUser != null && (existing == null || existing.userId == fbUser.uid) &&
      (connectivityObserver == null || isNetworkConnected())
    ) {
      fs.removeBookmark(id).onFailure { err ->
        Log.w("TtsRepository", "Failed to delete bookmark $id from cloud", err)
      }
    }
  }

  // --- Announcements ---
  fun getPublishedAnnouncementsFlow(): Flow<List<AnnouncementEntity>> = announcementDao.getPublishedAnnouncementsFlow()
  fun getAllAnnouncementsFlow(): Flow<List<AnnouncementEntity>> = announcementDao.getAllAnnouncementsFlow()

  suspend fun saveAnnouncement(announcement: AnnouncementEntity, isNewDocument: Boolean = false) = withContext(Dispatchers.IO) {
    val cleanAnnouncement = announcement.copy(
      id = FirestoreRepository.normalizeDocId(announcement.id, "ann")
    )
    firestoreRepository?.let { fs ->
      if (FirebaseAuth.getInstance().currentUser == null) {
        throw IllegalStateException("Google Administrator sign-in required to broadcast announcements to cloud.")
      }
      fs.saveAnnouncement(cleanAnnouncement, isNewDocument = isNewDocument).getOrElse { throw it }
    }
    announcementDao.insertAnnouncement(cleanAnnouncement)
  }

  suspend fun deleteAnnouncement(id: String) = withContext(Dispatchers.IO) {
    val cleanId = FirestoreRepository.normalizeDocId(id, "ann")
    firestoreRepository?.let { fs ->
      if (FirebaseAuth.getInstance().currentUser == null) {
        throw IllegalStateException("Google Administrator sign-in required to delete announcements from cloud.")
      }
      fs.deleteAnnouncement(cleanId).getOrElse { throw it }
    }
    announcementDao.deleteAnnouncement(cleanId)
    if (cleanId != id) {
      announcementDao.deleteAnnouncement(id)
    }
  }

  // --- Access Codes & Premium Pass Management ---
  fun getAllAccessCodesFlow(): Flow<List<AccessCodeEntity>> = accessCodeDao.getAllAccessCodesFlow()

  suspend fun generateAccessCode(
    adminId: String,
    note: String = "Permanent Academic Access Pass",
    format: String = "NUMERIC",
    customCode: String? = null
  ): AccessCodeEntity = withContext(Dispatchers.IO) {
    val fbUser = FirebaseAuth.getInstance().currentUser
      ?: throw IllegalStateException("Authentication failure: Please sign in with your Google Admin account to publish access codes.")
    val fs = firestoreRepository ?: throw IllegalStateException("Cloud repository unavailable.")
    val eligibility = fs.verifyAdminEligibility(forceRefreshToken = false)
    val admin = _currentUser.value
    val isAuthorizedAdmin = eligibility.isAuthorizedAdmin ||
      isAdminRole(admin?.role) ||
      (eligibility.isEmailVerified && isSystemAdminEmail(eligibility.email ?: fbUser.email ?: ""))
    if (!isAuthorizedAdmin) {
      if (eligibility.networkError != null) {
        throw IllegalStateException("Network connectivity error: Unable to verify admin permissions with Firestore (${eligibility.networkError}). Check your internet connection and retry.")
      }
      throw IllegalStateException("Missing administrator permissions: Account '${eligibility.email ?: fbUser.email}' is not authorized to generate access codes.")
    }

    val finalCode = if (!customCode.isNullOrBlank()) {
      val sanitized = customCode.trim().uppercase()
      if (!sanitized.matches(Regex("^[A-Z0-9_-]{6}$"))) {
        throw IllegalArgumentException("Custom access code must be 6 characters using A-Z, 0-9, '-' or '_'.")
      }
      sanitized
    } else {
      generateUnique6CharKey(format)
    }

    val now = System.currentTimeMillis()
    val entity = AccessCodeEntity(
      code = finalCode,
      createdAt = now,
      expiresAt = now + (365L * 24 * 60 * 60 * 1000L), // 1-year valid redemption window
      createdByAdminId = fbUser.uid.ifBlank { adminId },
      isRedeemed = false,
      note = note.ifBlank { "Permanent Academic Access Pass" }
    )

    val saveRes = fs.saveAccessCode(entity, isNewDocument = customCode.isNullOrBlank())
    if (saveRes.isFailure) {
      throw saveRes.exceptionOrNull() ?: Exception("Failed to publish access code to cloud database.")
    }
    accessCodeDao.insertAccessCode(entity)
    entity
  }

  private suspend fun generateUnique6CharKey(format: String): String {
    val charPool = when (format) {
      "ALPHANUMERIC" -> "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"
      "NUMERIC" -> "0123456789"
      "SPECIAL" -> "23456789ABCDEFGHJKLMNPQRSTUVWXYZ-_"
      else -> "0123456789"
    }
    repeat(12) {
      val generated = buildString(6) {
        repeat(6) {
          append(charPool[secureRandom.nextInt(charPool.length)])
        }
      }
      if (accessCodeDao.getAccessCode(generated) == null) {
        return generated
      }
    }
    return buildString(6) {
      repeat(6) {
        append(charPool[secureRandom.nextInt(charPool.length)])
      }
    }
  }

  private fun recordFailedRedemptionAttempt(nowMs: Long) {
    synchronized(redemptionLock) {
      failedRedemptionCount += 1
      if (failedRedemptionCount >= MAX_FAILED_REDEMPTIONS) {
        redemptionCooldownUntilMs = nowMs + REDEMPTION_COOLDOWN_MS
        failedRedemptionCount = 0
      }
    }
  }

  suspend fun redeemAccessCode(userId: String, userEmail: String, rawCode: String): Result<Boolean> = withContext(Dispatchers.IO) {
    val attemptTime = System.currentTimeMillis()
    val cooldownRemainingMs = synchronized(redemptionLock) {
      (redemptionCooldownUntilMs - attemptTime).coerceAtLeast(0L)
    }
    if (cooldownRemainingMs > 0L) {
      val remainingSec = ((cooldownRemainingMs + 999L) / 1000L).coerceAtLeast(1L)
      return@withContext Result.failure(
        Exception("Too many invalid access code attempts. Please wait ${remainingSec}s before trying again.")
      )
    }

    val cleanCode = rawCode.trim().uppercase()
    if (!ACCESS_CODE_PATTERN.matches(cleanCode)) {
      recordFailedRedemptionAttempt(attemptTime)
      return@withContext Result.failure(
        Exception("Access code must be 6 characters using letters A-Z, digits 0-9, '-' or '_'.")
      )
    }
    if (!isNetworkConnected()) {
      return@withContext Result.failure(Exception("Active internet connection required to validate access code. Please connect to the internet."))
    }
    val fs = firestoreRepository ?: return@withContext Result.failure(Exception("Backend service unavailable. Please check your connection."))

    // Atomic server verification in Firestore
    val cloudResult = fs.redeemCloudAccessCode(cleanCode, userId, userEmail)
    if (cloudResult.isFailure) {
      recordFailedRedemptionAttempt(System.currentTimeMillis())
      val err = cloudResult.exceptionOrNull()
      return@withContext Result.failure(err ?: Exception("Access code validation failed on server."))
    }

    synchronized(redemptionLock) {
      failedRedemptionCount = 0
      redemptionCooldownUntilMs = 0L
    }

    val now = System.currentTimeMillis()
    userDao.updateUserPremium(userId, true, cleanCode, now)
    val localCode = accessCodeDao.getAccessCode(cleanCode)
    if (localCode != null) {
      accessCodeDao.updateAccessCode(
        localCode.copy(
          isRedeemed = true,
          redeemedByUserId = userId,
          redeemedByEmail = userEmail,
          redeemedAt = now
        )
      )
    }

    // Update active user in memory - now unlocks across all devices where this account is used
    _currentUser.value = _currentUser.value?.copy(isPremium = true, activationCode = cleanCode, activatedAt = now)
    Result.success(true)
  }

  suspend fun unlockDeviceMaterials() = withContext(Dispatchers.IO) {
    // Only premium users can unlock materials
    _currentUser.value?.let { user ->
      if (user.isPremium || isAdminRole(user.role)) {
        _isDeviceUnlocked.value = true
      }
    }
  }

  suspend fun deleteAccessCode(code: String) = withContext(Dispatchers.IO) {
    firestoreRepository?.let { fs ->
      if (FirebaseAuth.getInstance().currentUser == null) {
        throw IllegalStateException("Google Administrator sign-in required to delete access codes from cloud.")
      }
      val res = fs.deleteAccessCode(code)
      if (res.isFailure) {
        val err = res.exceptionOrNull()?.message ?: "Unknown cloud error"
        throw IllegalStateException("Failed to delete access code from cloud database: $err")
      }
    }
    accessCodeDao.deleteAccessCode(code)
  }

  // --- Download & Offline Access System ---
  fun getDownloadedKeysFlow(userId: String): Flow<List<String>> = prefDao.getDownloadedKeysFlow(userId)
  fun getAllDownloadedKeysFlow(): Flow<List<String>> = prefDao.getAllDownloadedKeysFlow()

  suspend fun markResourceDownloaded(
    userId: String,
    resourceType: String,
    resourceId: String,
    courseId: String? = null
  ) = withContext(Dispatchers.IO) {
    if (userId.isBlank()) return@withContext
    prefDao.setPreference(UserPreferenceEntity("dl_${userId}_${resourceType}_${resourceId}", "true"))
    if (courseId != null && courseId.isNotBlank()) {
      prefDao.setPreference(UserPreferenceEntity("dl_${userId}_COURSE_${courseId}", "true"))
    }
  }

  suspend fun isResourceDownloaded(
    userId: String,
    resourceType: String,
    resourceId: String,
    courseId: String? = null
  ): Boolean = withContext(Dispatchers.IO) {
    if (userId.isBlank()) return@withContext false
    if (isAdminRole(_currentUser.value?.role)) return@withContext true
    val itemDownloaded = prefDao.getPreference("dl_${userId}_${resourceType}_${resourceId}") == "true"
    if (itemDownloaded) return@withContext true
    if (courseId != null && courseId.isNotBlank()) {
      val courseDownloaded = prefDao.getPreference("dl_${userId}_COURSE_${courseId}") == "true"
      if (courseDownloaded) return@withContext true
    }
    false
  }

  suspend fun downloadCourseForOffline(userId: String, courseId: String): Result<Int> = withContext(Dispatchers.IO) {
    if (!isNetworkConnected()) {
      return@withContext Result.failure(Exception("Active internet connection required to download courses for offline study."))
    }
    if (userId.isBlank()) {
      return@withContext Result.failure(Exception("User must be signed in to download content."))
    }

    prefDao.setPreference(UserPreferenceEntity("dl_${userId}_COURSE_${courseId}", "true"))

    val notes = noteDao.getNotesForCourse(courseId)
    notes.forEach { note ->
      prefDao.setPreference(UserPreferenceEntity("dl_${userId}_NOTE_${note.id}", "true"))
    }

    val exams = pastExamDao.getPastExamsForCourse(courseId)
    exams.forEach { exam ->
      prefDao.setPreference(UserPreferenceEntity("dl_${userId}_EXAM_${exam.id}", "true"))
    }

    prefDao.setPreference(UserPreferenceEntity("dl_${userId}_QUIZ_${courseId}", "true"))
    val topics = topicDao.getTopicsForCourse(courseId)
    topics.forEach { topic ->
      prefDao.setPreference(UserPreferenceEntity("dl_${userId}_QUIZ_${topic.id}", "true"))
    }

    val totalCount = 1 + notes.size + exams.size + topics.size
    Result.success(totalCount)
  }

  suspend fun downloadNoteForOffline(userId: String, noteId: String, courseId: String? = null): Result<Boolean> = withContext(Dispatchers.IO) {
    if (!isNetworkConnected()) {
      return@withContext Result.failure(Exception("Active internet connection required to download lecture notes."))
    }
    if (userId.isBlank()) {
      return@withContext Result.failure(Exception("User must be signed in to download content."))
    }
    prefDao.setPreference(UserPreferenceEntity("dl_${userId}_NOTE_${noteId}", "true"))
    if (courseId != null && courseId.isNotBlank()) {
      prefDao.setPreference(UserPreferenceEntity("dl_${userId}_COURSE_${courseId}", "true"))
    }
    Result.success(true)
  }

  suspend fun downloadPastExamForOffline(userId: String, examId: String, courseId: String? = null): Result<Boolean> = withContext(Dispatchers.IO) {
    if (!isNetworkConnected()) {
      return@withContext Result.failure(Exception("Active internet connection required to download past examination papers."))
    }
    if (userId.isBlank()) {
      return@withContext Result.failure(Exception("User must be signed in to download content."))
    }
    prefDao.setPreference(UserPreferenceEntity("dl_${userId}_EXAM_${examId}", "true"))
    if (courseId != null && courseId.isNotBlank()) {
      prefDao.setPreference(UserPreferenceEntity("dl_${userId}_COURSE_${courseId}", "true"))
    }
    Result.success(true)
  }

  suspend fun downloadQuizForOffline(userId: String, quizId: String, courseId: String? = null): Result<Boolean> = withContext(Dispatchers.IO) {
    if (!isNetworkConnected()) {
      return@withContext Result.failure(Exception("Active internet connection required to download quizzes."))
    }
    if (userId.isBlank()) {
      return@withContext Result.failure(Exception("User must be signed in to download content."))
    }
    prefDao.setPreference(UserPreferenceEntity("dl_${userId}_QUIZ_${quizId}", "true"))
    if (courseId != null && courseId.isNotBlank()) {
      prefDao.setPreference(UserPreferenceEntity("dl_${userId}_COURSE_${courseId}", "true"))
    }
    Result.success(true)
  }

  // --- Safe Cloud-First Curriculum Verification (NEVER overwrites existing cloud courses) ---
  suspend fun resetDatabase() = withContext(Dispatchers.IO) {
    val fs = firestoreRepository
    if (fs != null && FirebaseAuth.getInstance().currentUser != null) {
      val cloudIsEmpty = fs.isCloudDatabaseEmpty()
      if (cloudIsEmpty) {
        AppDatabase.populateDatabase(database)
        initialize()
        seedDatabaseToCloud(fs)
      } else {
        // Cloud already holds curriculum data (e.g., admin's courses & notes): sync instead of overwriting!
        syncFromCloudNow()
      }
    } else {
      AppDatabase.populateDatabase(database)
      initialize()
    }
  }

  // --- Offline Persistence & Cache Diagnostics ---
  suspend fun getOfflineCacheStats(userId: String? = null): OfflineCacheStats = withContext(Dispatchers.IO) {
    val courses = courseDao.getCount()
    val topics = topicDao.getAllTopics().size
    val questions = questionDao.getCount()
    val notes = noteDao.getCount()
    val pastExams = pastExamDao.getCount()
    val attempts = if (!userId.isNullOrBlank()) quizAttemptDao.getAttemptsForUser(userId).size else 0
    val bookmarks = if (!userId.isNullOrBlank()) bookmarkDao.getCountForUser(userId) else 0
    val verifiedTimeStr = prefDao.getPreference("offline_cache_verified_at")
    val verifiedTime = verifiedTimeStr?.toLongOrNull() ?: System.currentTimeMillis()

    OfflineCacheStats(
      cachedCoursesCount = courses,
      cachedTopicsCount = topics,
      cachedQuestionsCount = questions,
      cachedNotesCount = notes,
      cachedPastExamsCount = pastExams,
      cachedQuizAttemptsCount = attempts,
      cachedBookmarksCount = bookmarks,
      isOfflineReady = courses > 0 && questions > 0 && notes > 0,
      lastCacheVerifiedAt = verifiedTime
    )
  }

  suspend fun refreshAndVerifyOfflineCache(): OfflineCacheStats = withContext(Dispatchers.IO) {
    if (courseDao.getCount() == 0) courseDao.insertCourses(SeedData.getCourses())
    if (topicDao.getAllTopics().isEmpty()) topicDao.insertTopics(SeedData.getTopics())
    if (questionDao.getCount() == 0) questionDao.insertQuestions(SeedData.getQuestions())
    if (noteDao.getCount() == 0) noteDao.insertNotes(SeedData.getNotes())
    if (pastExamDao.getCount() == 0) pastExamDao.insertPastExams(SeedData.getPastExams())
    prefDao.setPreference(UserPreferenceEntity("offline_cache_verified_at", System.currentTimeMillis().toString()))
    getOfflineCacheStats(_currentUser.value?.id)
  }
}
