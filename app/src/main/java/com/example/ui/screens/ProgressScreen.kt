package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assignment
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkRemove
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PriorityHigh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Style
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.model.BookmarkEntity
import com.example.data.local.model.CourseEntity
import com.example.data.local.model.QuizAttemptEntity
import com.example.data.local.model.TopicEntity
import com.example.data.local.model.UserEntity
import com.example.data.repository.WeakTopicSummary
import com.example.ui.components.DetailTopBar
import com.example.ui.theme.AcademicGold
import com.example.ui.theme.ErrorRed
import com.example.ui.theme.SuccessGreen

@Composable
fun ProgressScreen(
  user: UserEntity?,
  attempts: List<QuizAttemptEntity>,
  weakTopics: List<WeakTopicSummary>,
  courses: List<CourseEntity>,
  onPracticeWeakTopic: (WeakTopicSummary) -> Unit,
  onBackClick: () -> Unit = {},
  onOpenFlashcards: () -> Unit = {},
  modifier: Modifier = Modifier
) {
  val totalFromAttempts = attempts.sumOf { it.totalQuestions }
  val correctFromAttempts = attempts.sumOf { it.correctCount }
  val totalQuestions = totalFromAttempts.coerceAtLeast(user?.questionsAnsweredCount ?: 0)
  val correctCount = correctFromAttempts.coerceAtLeast(user?.correctAnswersCount ?: 0)
  val accuracy = if (totalQuestions > 0) ((correctCount * 100) / totalQuestions).coerceIn(0, 100) else 0
  val streak = user?.streakDays ?: 1

  val courseMasteryList = remember(attempts, courses) {
    attempts
      .groupBy { it.courseId }
      .map { (courseId, courseAttempts) ->
        val courseName = courses.find { it.id == courseId }?.title
          ?: courseAttempts.firstOrNull()?.courseTitle
          ?: "General Course"
        val totalQ = courseAttempts.sumOf { it.totalQuestions }.coerceAtLeast(1)
        val correctQ = courseAttempts.sumOf { it.correctCount }
        val pct = ((correctQ * 100) / totalQ).coerceIn(0, 100)
        Triple(courseName, pct, courseAttempts.size)
      }
      .sortedByDescending { it.second }
  }

  Column(
    modifier = modifier
      .fillMaxSize()
      .testTag("progress_screen")
  ) {
    DetailTopBar(
      title = "Progress & Analytics",
      subtitle = "Mastery, streaks & quiz history",
      onBackClick = onBackClick
    )

    LazyColumn(
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
      // 1. Overall Stats Header
      item {
      Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(2.dp),
        modifier = Modifier.fillMaxWidth()
      ) {
        Column(modifier = Modifier.padding(18.dp)) {
          Text(
            text = "Academic Performance Summary",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurface
          )
          Spacer(modifier = Modifier.height(14.dp))
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceAround
          ) {
            ProgressStatItem(
              label = "Total Solved",
              value = "$totalQuestions",
              icon = Icons.Default.CheckCircle,
              tint = MaterialTheme.colorScheme.primary
            )
            ProgressStatItem(
              label = "Accuracy",
              value = "$accuracy%",
              icon = Icons.Default.Speed,
              tint = SuccessGreen
            )
            ProgressStatItem(
              label = "Study Streak",
              value = "$streak Days",
              icon = Icons.Default.LocalFireDepartment,
              tint = AcademicGold
            )
          }
        }
      }
    }

    // 1b. Course Mastery Breakdown + Flashcards Jump
    if (courseMasteryList.isNotEmpty()) {
      item {
        Card(
          shape = RoundedCornerShape(16.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          elevation = CardDefaults.cardElevation(2.dp),
          modifier = Modifier.fillMaxWidth()
        ) {
          Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              Icon(
                imageVector = Icons.Default.BarChart,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
              )
              Text(
                text = "Course Mastery Breakdown",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface
              )
            }

            courseMasteryList.forEach { (courseName, pct, attemptCount) ->
              Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Text(
                    text = courseName,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                  )
                  Text(
                    text = "$pct% ($attemptCount ${if (attemptCount == 1) "quiz" else "quizzes"})",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = if (pct >= 70) SuccessGreen else MaterialTheme.colorScheme.primary
                  )
                }
                LinearProgressIndicator(
                  progress = { (pct / 100f).coerceIn(0.05f, 1f) },
                  modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp)),
                  color = if (pct >= 70) SuccessGreen else MaterialTheme.colorScheme.primary,
                  trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
              }
            }
          }
        }
      }
    }

    item {
      OutlinedButton(
        onClick = onOpenFlashcards,
        modifier = Modifier
          .fillMaxWidth()
          .height(48.dp)
          .testTag("progress_open_flashcards_button"),
        shape = RoundedCornerShape(14.dp)
      ) {
        Icon(Icons.Default.Style, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text("Boost Retention with Smart AI Flashcards", fontWeight = FontWeight.Bold)
      }
    }

    // 2. Weak Topics (Actionable Remediation)
    item {
      Column {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.padding(bottom = 8.dp)
        ) {
          Icon(
            imageVector = Icons.Default.PriorityHigh,
            contentDescription = null,
            tint = ErrorRed,
            modifier = Modifier.size(20.dp)
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            text = "Weak Topics Requiring Practice",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onBackground
          )
        }

        if (weakTopics.isEmpty()) {
          Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = SuccessGreen.copy(alpha = 0.1f)),
            modifier = Modifier.fillMaxWidth()
          ) {
            Row(
              modifier = Modifier.padding(16.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = SuccessGreen)
              Spacer(modifier = Modifier.width(12.dp))
              Text(
                text = "Great job! No weak topics detected yet. Keep practicing quizzes to track mastery.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
              )
            }
          }
        } else {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            weakTopics.forEach { topic ->
              Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(1.dp),
                modifier = Modifier.fillMaxWidth()
              ) {
                Row(
                  modifier = Modifier.padding(14.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween
                ) {
                  Column(modifier = Modifier.weight(1f)) {
                    Text(
                      text = topic.courseTitle,
                      style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                      text = topic.topicTitle,
                      style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                      color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                      text = "Accuracy: ${topic.accuracyPercent}% (${topic.questionsAttempted} Qs)",
                      style = MaterialTheme.typography.bodySmall,
                      color = ErrorRed
                    )
                  }

                  Button(
                    onClick = { onPracticeWeakTopic(topic) },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                  ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Practice", style = MaterialTheme.typography.labelSmall)
                  }
                }
              }
            }
          }
        }
      }
    }

    // 3. Recent Quiz Attempts
    item {
      Text(
        text = "Recent Quiz History",
        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
        color = MaterialTheme.colorScheme.onBackground
      )
    }

    if (attempts.isEmpty()) {
      item {
        Card(
          shape = RoundedCornerShape(14.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth()
        ) {
          Text(
            text = "No quiz attempts recorded yet. Start practicing from any course or topic!",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp)
          )
        }
      }
    } else {
      items(attempts) { attempt ->
        Card(
          shape = RoundedCornerShape(14.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          elevation = CardDefaults.cardElevation(1.dp),
          modifier = Modifier.fillMaxWidth()
        ) {
          Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = attempt.courseTitle,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
              )
              Text(
                text = if (!attempt.topicTitle.isNullOrBlank()) attempt.topicTitle else if (attempt.isExamMode) "Exam Simulation" else "General Practice",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
              Text(
                text = "${attempt.correctCount}/${attempt.totalQuestions} Correct • ${attempt.timeSpentSeconds}s",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
              )
            }

            Surface(
              color = if (attempt.scorePercent >= 70) SuccessGreen.copy(alpha = 0.15f) else ErrorRed.copy(alpha = 0.15f),
              shape = RoundedCornerShape(8.dp)
            ) {
              Text(
                text = "${attempt.scorePercent}%",
                style = MaterialTheme.typography.titleMedium.copy(
                  fontWeight = FontWeight.Bold,
                  color = if (attempt.scorePercent >= 70) SuccessGreen else ErrorRed
                ),
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
              )
            }
          }
        }
      }
    }
  }
  }
}

@Composable
private fun ProgressStatItem(
  label: String,
  value: String,
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  tint: Color
) {
  Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
    Spacer(modifier = Modifier.height(4.dp))
    Text(
      text = value,
      style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
      color = MaterialTheme.colorScheme.onSurface
    )
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant
    )
  }
}

@Composable
fun BookmarksScreen(
  bookmarks: List<BookmarkEntity>,
  onRemoveBookmark: (String) -> Unit,
  onOpenItem: (BookmarkEntity) -> Unit,
  onBackClick: () -> Unit,
  modifier: Modifier = Modifier
) {
  var selectedTab by remember { mutableIntStateOf(0) }
  val tabTitles = listOf("All Bookmarks", "Questions", "Notes")

  val filteredBookmarks = when (selectedTab) {
    1 -> bookmarks.filter { it.itemType == "QUESTION" }
    2 -> bookmarks.filter { it.itemType == "NOTE" }
    else -> bookmarks
  }

  Column(
    modifier = modifier
      .fillMaxSize()
      .testTag("bookmarks_screen")
  ) {
    DetailTopBar(
      title = "Saved Bookmarks",
      subtitle = "${bookmarks.size} items saved",
      onBackClick = onBackClick
    )

    TabRow(selectedTabIndex = selectedTab) {
      tabTitles.forEachIndexed { index, title ->
        Tab(
          selected = selectedTab == index,
          onClick = { selectedTab = index },
          text = { Text(title) }
        )
      }
    }

    if (filteredBookmarks.isEmpty()) {
      EmptyStateView("No bookmarks saved in this category.")
    } else {
      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
      ) {
        items(filteredBookmarks) { bm ->
          Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(1.dp),
            modifier = Modifier
              .fillMaxWidth()
              .clickable { onOpenItem(bm) }
          ) {
            Row(
              modifier = Modifier.padding(14.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Surface(
                  color = if (bm.itemType == "QUESTION") MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.primaryContainer,
                  shape = RoundedCornerShape(4.dp)
                ) {
                  Text(
                    text = "${bm.courseTitle} • ${bm.itemType}",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                  )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                  text = bm.title,
                  style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                  color = MaterialTheme.colorScheme.onSurface
                )
              }

              IconButton(onClick = { onRemoveBookmark(bm.id) }) {
                Icon(
                  imageVector = Icons.Default.BookmarkRemove,
                  contentDescription = "Remove",
                  tint = MaterialTheme.colorScheme.error
                )
              }
            }
          }
        }
      }
    }
  }
}
