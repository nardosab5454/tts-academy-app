package com.example.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.model.CourseEntity
import com.example.ui.components.DetailTopBar
import com.example.ui.theme.AcademicGold
import com.example.ui.theme.ErrorRed
import com.example.ui.theme.SuccessGreen
import kotlinx.coroutines.delay
import java.util.Locale

data class GpaCourseEntry(
  val id: String,
  val name: String,
  val creditHours: Int,
  val gradeLetter: String
)

object EthiopianGpaScale {
  val orderedGrades = listOf("A+", "A", "A-", "B+", "B", "B-", "C+", "C", "C-", "D", "F")

  fun gradeToPoints(letter: String): Double = when (letter.trim().uppercase()) {
    "A+", "A" -> 4.0
    "A-" -> 3.75
    "B+" -> 3.5
    "B" -> 3.0
    "B-" -> 2.75
    "C+" -> 2.5
    "C" -> 2.0
    "C-" -> 1.75
    "D" -> 1.0
    else -> 0.0
  }

  fun calculateSemesterGpa(entries: List<GpaCourseEntry>): Double {
    val totalCredits = entries.sumOf { it.creditHours.coerceAtLeast(0) }
    if (totalCredits == 0) return 0.0
    val weightedPoints = entries.sumOf { it.creditHours.coerceAtLeast(0) * gradeToPoints(it.gradeLetter) }
    return weightedPoints / totalCredits
  }

  fun standingLabel(gpa: Double): String = when {
    gpa >= 3.75 -> "Very Great Distinction"
    gpa >= 3.50 -> "Great Distinction"
    gpa >= 3.25 -> "Distinction"
    gpa >= 2.00 -> "Good Academic Standing"
    gpa >= 1.75 -> "Academic Warning"
    else -> "Academic Probation Risk"
  }
}

private enum class FocusPreset(val label: String, val focusMinutes: Int, val breakMinutes: Int) {
  CLASSIC("Classic 25/5", 25, 5),
  DEEP("Exam Deep 50/10", 50, 10),
  SPRINT("Rapid 15/3", 15, 3)
}

@Composable
fun StudyToolsScreen(
  courses: List<CourseEntity>,
  onSessionCompleted: (String) -> Unit,
  onBackClick: () -> Unit,
  modifier: Modifier = Modifier
) {
  var selectedTab by remember { mutableIntStateOf(0) }

  Column(
    modifier = modifier
      .fillMaxSize()
      .navigationBarsPadding()
      .testTag("study_tools_screen")
  ) {
    DetailTopBar(
      title = "Study Studio & Tools",
      subtitle = "Focus Timer & Ethiopian 4.0 GPA Calculator",
      onBackClick = onBackClick
    )

    TabRow(selectedTabIndex = selectedTab) {
      Tab(
        selected = selectedTab == 0,
        onClick = { selectedTab = 0 },
        text = { Text("Focus Timer") },
        icon = { Icon(Icons.Default.Timer, contentDescription = null, modifier = Modifier.size(18.dp)) },
        modifier = Modifier.testTag("study_tools_timer_tab")
      )
      Tab(
        selected = selectedTab == 1,
        onClick = { selectedTab = 1 },
        text = { Text("GPA Calculator") },
        icon = { Icon(Icons.Default.Calculate, contentDescription = null, modifier = Modifier.size(18.dp)) },
        modifier = Modifier.testTag("study_tools_gpa_tab")
      )
    }

    when (selectedTab) {
      0 -> FocusTimerTab(
        courses = courses,
        onSessionCompleted = onSessionCompleted
      )
      1 -> GpaCalculatorTab(courses = courses)
    }
  }
}

@Composable
private fun FocusTimerTab(
  courses: List<CourseEntity>,
  onSessionCompleted: (String) -> Unit
) {
  var selectedPreset by remember { mutableStateOf(FocusPreset.CLASSIC) }
  var isBreakMode by remember { mutableStateOf(false) }
  var isRunning by remember { mutableStateOf(false) }
  var remainingSeconds by remember { mutableIntStateOf(selectedPreset.focusMinutes * 60) }
  var completedSessions by remember { mutableIntStateOf(0) }
  var selectedCourseCode by remember(courses) { mutableStateOf(courses.firstOrNull()?.code ?: "General Study") }

  val totalSeconds = (if (isBreakMode) selectedPreset.breakMinutes else selectedPreset.focusMinutes) * 60
  val progress = if (totalSeconds > 0) {
    (remainingSeconds.toFloat() / totalSeconds.toFloat()).coerceIn(0f, 1f)
  } else 0f
  val animatedProgress by animateFloatAsState(targetValue = progress, label = "timer_ring")

  LaunchedEffect(isRunning, remainingSeconds, isBreakMode) {
    if (isRunning && remainingSeconds > 0) {
      delay(1_000L)
      remainingSeconds -= 1
    } else if (isRunning && remainingSeconds == 0) {
      isRunning = false
      if (!isBreakMode) {
        completedSessions += 1
        onSessionCompleted("Focus session complete for $selectedCourseCode! Take a ${selectedPreset.breakMinutes}m break.")
        isBreakMode = true
        remainingSeconds = selectedPreset.breakMinutes * 60
      } else {
        onSessionCompleted("Break finished! Ready for your next focus sprint.")
        isBreakMode = false
        remainingSeconds = selectedPreset.focusMinutes * 60
      }
    }
  }

  val mins = remainingSeconds / 60
  val secs = remainingSeconds % 60
  val timeFormatted = String.format(Locale.US, "%02d:%02d", mins, secs)

  val ringColor = if (isBreakMode) SuccessGreen else MaterialTheme.colorScheme.primary
  val trackColor = MaterialTheme.colorScheme.surfaceVariant

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
    horizontalAlignment = Alignment.CenterHorizontally
  ) {
    item {
      LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(FocusPreset.entries) { preset ->
          FilterChip(
            selected = selectedPreset == preset,
            onClick = {
              selectedPreset = preset
              isRunning = false
              isBreakMode = false
              remainingSeconds = preset.focusMinutes * 60
            },
            label = { Text(preset.label) }
          )
        }
      }
    }

    item {
      Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(3.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)),
        modifier = Modifier.fillMaxWidth()
      ) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(24.dp),
          horizontalAlignment = Alignment.CenterHorizontally
        ) {
          Surface(
            shape = RoundedCornerShape(12.dp),
            color = if (isBreakMode) SuccessGreen.copy(alpha = 0.15f) else MaterialTheme.colorScheme.primaryContainer
          ) {
            Text(
              text = if (isBreakMode) "RECHARGE BREAK" else "FOCUS SPRINT • $selectedCourseCode",
              style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
              color = if (isBreakMode) SuccessGreen else MaterialTheme.colorScheme.onPrimaryContainer,
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
            )
          }

          Spacer(modifier = Modifier.height(22.dp))

          Box(
            modifier = Modifier.size(210.dp),
            contentAlignment = Alignment.Center
          ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
              val strokeWidth = 14.dp.toPx()
              drawArc(
                color = trackColor,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
              )
              drawArc(
                color = ringColor,
                startAngle = -90f,
                sweepAngle = 360f * animatedProgress,
                useCenter = false,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
              )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
              Text(
                text = timeFormatted,
                style = MaterialTheme.typography.displaySmall.copy(
                  fontWeight = FontWeight.ExtraBold,
                  letterSpacing = 1.sp
                ),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.testTag("focus_timer_display")
              )
              Text(
                text = "$completedSessions sessions completed",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
          }

          Spacer(modifier = Modifier.height(22.dp))

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
          ) {
            OutlinedButton(
              onClick = {
                isRunning = false
                remainingSeconds = (if (isBreakMode) selectedPreset.breakMinutes else selectedPreset.focusMinutes) * 60
              },
              shape = RoundedCornerShape(14.dp),
              modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .testTag("focus_timer_reset_button")
            ) {
              Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Text("Reset", fontWeight = FontWeight.Bold)
            }

            Button(
              onClick = { isRunning = !isRunning },
              shape = RoundedCornerShape(14.dp),
              modifier = Modifier
                .weight(1.3f)
                .height(48.dp)
                .testTag("focus_timer_toggle_button")
            ) {
              Icon(
                imageVector = if (isRunning) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text(if (isRunning) "Pause" else "Start Focus", fontWeight = FontWeight.Bold)
            }
          }
        }
      }
    }

    if (courses.isNotEmpty()) {
      item {
        Column(modifier = Modifier.fillMaxWidth()) {
          Text(
            text = "Studying Course",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(bottom = 8.dp)
          )
          LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(courses) { course ->
              FilterChip(
                selected = selectedCourseCode == course.code,
                onClick = { selectedCourseCode = course.code },
                label = { Text(course.code) }
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun GpaCalculatorTab(
  courses: List<CourseEntity>
) {
  val entries = remember {
    mutableStateListOf<GpaCourseEntry>().apply {
      val initial = courses.take(4)
      if (initial.isNotEmpty()) {
        initial.forEachIndexed { idx, course ->
          add(GpaCourseEntry(id = "gpa_$idx", name = "${course.code} • ${course.title}", creditHours = 3, gradeLetter = "A"))
        }
      } else {
        add(GpaCourseEntry("gpa_0", "MATH 101 • Calculus I", 3, "A"))
        add(GpaCourseEntry("gpa_1", "PHYS 101 • General Physics", 3, "A-"))
        add(GpaCourseEntry("gpa_2", "ENGL 101 • Communicative English", 3, "B+"))
      }
    }
  }
  var newCourseName by remember { mutableStateOf("") }
  var newCredits by remember { mutableIntStateOf(3) }
  var newGrade by remember { mutableStateOf("A") }

  val semesterGpa = EthiopianGpaScale.calculateSemesterGpa(entries)
  val totalCredits = entries.sumOf { it.creditHours }
  val standing = EthiopianGpaScale.standingLabel(semesterGpa)
  val gpaColor = when {
    semesterGpa >= 3.25 -> SuccessGreen
    semesterGpa >= 2.0 -> AcademicGold
    else -> ErrorRed
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    // Live GPA Summary Card
    item {
      Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(3.dp),
        border = BorderStroke(1.dp, gpaColor.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth()
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(20.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = "SEMESTER GPA (4.0 SCALE)",
              style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.8.sp
              ),
              color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
              text = standing,
              style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
              color = gpaColor
            )
            Text(
              text = "${entries.size} courses • $totalCredits total credit hours",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }

          Surface(
            shape = RoundedCornerShape(16.dp),
            color = gpaColor.copy(alpha = 0.14f)
          ) {
            Text(
              text = String.format(Locale.US, "%.2f", semesterGpa),
              style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Black),
              color = gpaColor,
              modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .testTag("gpa_score_value")
            )
          }
        }
      }
    }

    // Add Course Form
    item {
      Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)),
        modifier = Modifier.fillMaxWidth()
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(
            text = "Add Course to Calculation",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
          )
          OutlinedTextField(
            value = newCourseName,
            onValueChange = { newCourseName = it.take(60) },
            placeholder = { Text("Course name (e.g., Logic 101)") },
            singleLine = true,
            modifier = Modifier
              .fillMaxWidth()
              .testTag("gpa_course_name_input")
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text("Cr.Hrs:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            listOf(2, 3, 4, 5).forEach { cr ->
              FilterChip(
                selected = newCredits == cr,
                onClick = { newCredits = cr },
                label = { Text("$cr") }
              )
            }
          }
          LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(EthiopianGpaScale.orderedGrades) { g ->
              FilterChip(
                selected = newGrade == g,
                onClick = { newGrade = g },
                label = { Text(g) }
              )
            }
          }
          Button(
            onClick = {
              val clean = newCourseName.trim().ifBlank { "Course ${entries.size + 1}" }
              entries.add(
                GpaCourseEntry(
                  id = "gpa_${System.currentTimeMillis()}",
                  name = clean,
                  creditHours = newCredits,
                  gradeLetter = newGrade
                )
              )
              newCourseName = ""
            },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
              .fillMaxWidth()
              .height(48.dp)
              .testTag("gpa_add_course_button")
          ) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Add Course", fontWeight = FontWeight.Bold)
          }
        }
      }
    }

    // Course Rows
    itemsIndexed(entries, key = { _, item -> item.id }) { index, entry ->
      Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(1.dp),
        modifier = Modifier.fillMaxWidth()
      ) {
        Column(modifier = Modifier.padding(12.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = entry.name,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
              )
              Text(
                text = "${entry.creditHours} Cr.Hrs • Grade ${entry.gradeLetter} (${EthiopianGpaScale.gradeToPoints(entry.gradeLetter)})",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
            IconButton(onClick = { entries.removeAt(index) }) {
              Icon(Icons.Default.Delete, contentDescription = "Remove course", tint = MaterialTheme.colorScheme.error)
            }
          }
          LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(EthiopianGpaScale.orderedGrades) { grade ->
              FilterChip(
                selected = entry.gradeLetter == grade,
                onClick = { entries[index] = entry.copy(gradeLetter = grade) },
                label = { Text(grade, fontSize = 11.sp) }
              )
            }
          }
        }
      }
    }
  }
}
