package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Style
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.model.CourseEntity
import com.example.data.local.model.NoteEntity
import com.example.data.local.model.QuestionEntity
import com.example.data.remote.StudyFlashcard
import com.example.ui.components.DetailTopBar
import com.example.ui.theme.AcademicGold
import com.example.ui.theme.BrandBlueDark
import com.example.ui.theme.BrandBluePrimary
import com.example.ui.theme.SuccessGreen

@Composable
fun FlashcardsScreen(
  courses: List<CourseEntity>,
  notes: List<NoteEntity>,
  questions: List<QuestionEntity>,
  aiFlashcards: List<StudyFlashcard>,
  isGeneratingAiCards: Boolean,
  aiError: String?,
  isOnline: Boolean,
  onGenerateAiDeck: (course: CourseEntity, focusTopic: String) -> Unit,
  onClearAiError: () -> Unit,
  onBackClick: () -> Unit,
  modifier: Modifier = Modifier
) {
  var selectedCourseId by remember(courses) { mutableStateOf(courses.firstOrNull()?.id) }
  var showAiDialog by remember { mutableStateOf(false) }
  var shuffleSeed by remember { mutableIntStateOf(0) }

  val selectedCourse = courses.find { it.id == selectedCourseId } ?: courses.firstOrNull()

  val deckCards = remember(selectedCourseId, notes, questions, aiFlashcards, shuffleSeed) {
    val cid = selectedCourse?.id.orEmpty()
    val cCode = selectedCourse?.code ?: "TTS"
    val builtCards = mutableListOf<StudyFlashcard>()

    // 1. Put AI-generated cards for this course first so user sees them right away
    builtCards.addAll(aiFlashcards.filter { it.courseId == cid })

    // 2. Build offline formula & concept cards from published course notes
    notes.filter { it.courseId == cid && it.isPublished }.forEach { note ->
      if (note.keyFormulas.isNotBlank()) {
        builtCards.add(
          StudyFlashcard(
            id = "note_formula_${note.id}",
            courseId = cid,
            courseCode = cCode,
            frontPrompt = "Key Formulas — Ch.${note.chapterNumber}: ${note.title}",
            backAnswer = note.keyFormulas.trim(),
            hint = note.summary.take(120),
            tag = "Formula"
          )
        )
      }
      if (note.summary.isNotBlank()) {
        builtCards.add(
          StudyFlashcard(
            id = "note_summary_${note.id}",
            courseId = cid,
            courseCode = cCode,
            frontPrompt = "Explain the core concept of: ${note.title}",
            backAnswer = note.summary.trim(),
            hint = "Chapter ${note.chapterNumber} Lecture Notes",
            tag = "Concept"
          )
        )
      }
    }

    // 3. Build active-recall cards from verified practice questions
    questions.filter { it.courseId == cid && it.isPublished }.take(12).forEach { q ->
      val correctText = when (q.correctAnswer.trim().uppercase()) {
        "A" -> q.optionA
        "B" -> q.optionB
        "C" -> q.optionC
        "D" -> q.optionD
        else -> q.correctAnswer
      }
      builtCards.add(
        StudyFlashcard(
          id = "q_card_${q.id}",
          courseId = cid,
          courseCode = cCode,
          frontPrompt = q.questionText,
          backAnswer = buildString {
            append("Answer (${q.correctAnswer}): $correctText")
            if (q.explanationGeneral.isNotBlank()) {
              append("\n\n")
              append(q.explanationGeneral.trim())
            }
          },
          hint = if (q.isPastExam && !q.examYear.isNullOrBlank()) "Past Exam • ${q.examYear}" else "Difficulty: ${q.difficulty}",
          tag = if (q.isPastExam) "Past Exam" else "Practice Q"
        )
      )
    }

    if (shuffleSeed > 0) builtCards.shuffled() else builtCards
  }

  var currentIndex by remember(selectedCourseId, shuffleSeed, deckCards.size) { mutableIntStateOf(0) }
  var isFlipped by remember { mutableStateOf(false) }
  var showHint by remember { mutableStateOf(false) }
  var knownIds by remember(selectedCourseId) { mutableStateOf<Set<String>>(emptySet()) }
  var reviewIds by remember(selectedCourseId) { mutableStateOf<Set<String>>(emptySet()) }

  LaunchedEffect(currentIndex, selectedCourseId) {
    isFlipped = false
    showHint = false
  }

  val activeCard = deckCards.getOrNull(currentIndex)
  val rotation by animateFloatAsState(
    targetValue = if (isFlipped) 180f else 0f,
    animationSpec = spring(
      dampingRatio = Spring.DampingRatioMediumBouncy,
      stiffness = Spring.StiffnessMediumLow
    ),
    label = "flashcard_flip"
  )

  Column(
    modifier = modifier
      .fillMaxSize()
      .navigationBarsPadding()
      .testTag("flashcards_screen")
  ) {
    DetailTopBar(
      title = "Smart Flashcards Studio",
      subtitle = selectedCourse?.let { "${it.code} • ${deckCards.size} active-recall cards" } ?: "Select a course",
      onBackClick = onBackClick
    )

    Column(
      modifier = Modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(bottom = 24.dp)
    ) {
      // Course Deck Selector
      LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        items(courses) { course ->
          FilterChip(
            selected = course.id == selectedCourse?.id,
            onClick = { selectedCourseId = course.id },
            label = { Text(course.code, fontWeight = FontWeight.SemiBold) }
          )
        }
      }

      // Mastery Progress & AI Generator Bar
      Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(2.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)),
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp)
      ) {
        Column(modifier = Modifier.padding(14.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "Deck Mastery: ${knownIds.size} / ${deckCards.size}",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface
              )
              Text(
                text = if (reviewIds.isEmpty()) "Tap the card to flip and test recall" else "${reviewIds.size} flagged for review",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
              IconButton(
                onClick = { shuffleSeed += 1 },
                modifier = Modifier.testTag("flashcards_shuffle_button")
              ) {
                Icon(Icons.Default.Shuffle, contentDescription = "Shuffle deck", tint = MaterialTheme.colorScheme.primary)
              }
              Button(
                enabled = !isGeneratingAiCards && selectedCourse != null,
                onClick = {
                  onClearAiError()
                  showAiDialog = true
                },
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier.testTag("flashcards_ai_generate_button")
              ) {
                if (isGeneratingAiCards) {
                  CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary
                  )
                } else {
                  Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (isGeneratingAiCards) "Creating..." else "AI Deck", fontWeight = FontWeight.Bold, fontSize = 12.sp)
              }
            }
          }

          Spacer(modifier = Modifier.height(10.dp))

          val masteryFraction = if (deckCards.isNotEmpty()) {
            (knownIds.size.toFloat() / deckCards.size.toFloat()).coerceIn(0f, 1f)
          } else 0f
          LinearProgressIndicator(
            progress = { masteryFraction },
            modifier = Modifier
              .fillMaxWidth()
              .height(7.dp)
              .clip(RoundedCornerShape(4.dp)),
            color = SuccessGreen,
            trackColor = MaterialTheme.colorScheme.surfaceVariant
          )
        }
      }

      AnimatedVisibility(visible = !aiError.isNullOrBlank()) {
        Card(
          shape = RoundedCornerShape(14.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
          Text(
            text = aiError.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(12.dp)
          )
        }
      }

      Spacer(modifier = Modifier.height(16.dp))

      if (activeCard == null) {
        Card(
          shape = RoundedCornerShape(22.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
        ) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
          ) {
            Icon(
              imageVector = Icons.Default.Style,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(44.dp)
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
              text = "No Flashcards in This Course Yet",
              style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
              textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
              text = "Tap AI Deck above to instantly generate exam-ready flashcards for this course.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              textAlign = TextAlign.Center
            )
          }
        }
      } else {
        // Card Counter Pill
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(
            text = "Card ${currentIndex + 1} of ${deckCards.size}",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onBackground
          )
          Surface(
            shape = RoundedCornerShape(10.dp),
            color = if (activeCard.isAiGenerated) AcademicGold.copy(alpha = 0.22f) else MaterialTheme.colorScheme.primaryContainer
          ) {
            Text(
              text = if (activeCard.isAiGenerated) "AI • ${activeCard.tag}" else activeCard.tag,
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
              color = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )
          }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // 3D Flippable Flashcard
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(290.dp)
            .graphicsLayer {
              rotationY = rotation
              cameraDistance = 12f * density
            }
            .clip(RoundedCornerShape(24.dp))
            .clickable { isFlipped = !isFlipped }
            .testTag("flashcard_flip_surface")
        ) {
          val showingBack = rotation > 90f
          Card(
            shape = RoundedCornerShape(24.dp),
            elevation = CardDefaults.cardElevation(4.dp),
            modifier = Modifier
              .fillMaxSize()
              .graphicsLayer {
                if (showingBack) rotationY = 180f
              }
          ) {
            Box(
              modifier = Modifier
                .fillMaxSize()
                .background(
                  if (showingBack) {
                    Brush.verticalGradient(
                      listOf(
                        MaterialTheme.colorScheme.surface,
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                      )
                    )
                  } else {
                    Brush.verticalGradient(
                      listOf(BrandBlueDark, BrandBluePrimary)
                    )
                  }
                )
                .padding(22.dp)
            ) {
              Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.CenterHorizontally
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Text(
                    text = if (showingBack) "ANSWER & EXPLANATION" else "ACTIVE RECALL PROMPT",
                    style = MaterialTheme.typography.labelSmall.copy(
                      fontWeight = FontWeight.ExtraBold,
                      letterSpacing = 1.sp
                    ),
                    color = if (showingBack) MaterialTheme.colorScheme.primary else AcademicGold
                  )
                  Icon(
                    imageVector = Icons.Default.Flip,
                    contentDescription = "Tap to flip",
                    tint = if (showingBack) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.8f),
                    modifier = Modifier.size(18.dp)
                  )
                }

                Box(
                  modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                  contentAlignment = Alignment.Center
                ) {
                  Text(
                    text = if (showingBack) activeCard.backAnswer else activeCard.frontPrompt,
                    style = if (showingBack) {
                      MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium, lineHeight = 24.sp)
                    } else {
                      MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold, lineHeight = 28.sp)
                    },
                    color = if (showingBack) MaterialTheme.colorScheme.onSurface else Color.White,
                    textAlign = TextAlign.Center
                  )
                }

                Text(
                  text = if (showingBack) "Tap card to view question again" else "Tap anywhere on card to reveal answer",
                  style = MaterialTheme.typography.labelSmall,
                  color = if (showingBack) MaterialTheme.colorScheme.onSurfaceVariant else Color.White.copy(alpha = 0.78f)
                )
              }
            }
          }
        }

        // Optional Hint Reveal
        if (activeCard.hint.isNotBlank() && !isFlipped) {
          Spacer(modifier = Modifier.height(10.dp))
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center
          ) {
            if (!showHint) {
              TextButton(
                onClick = { showHint = true },
                modifier = Modifier.testTag("flashcard_show_hint_button")
              ) {
                Icon(Icons.Default.Lightbulb, contentDescription = null, tint = AcademicGold, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Show Study Hint")
              }
            } else {
              Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
              ) {
                Text(
                  text = "Hint: ${activeCard.hint}",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSecondaryContainer,
                  modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
              }
            }
          }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Mastery Action Buttons
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
          horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
          OutlinedButton(
            onClick = {
              reviewIds = reviewIds + activeCard.id
              knownIds = knownIds - activeCard.id
              currentIndex = (currentIndex + 1) % deckCards.size
            },
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
              .weight(1f)
              .height(48.dp)
              .testTag("flashcard_review_again_button")
          ) {
            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Review Again", fontWeight = FontWeight.Bold)
          }

          Button(
            onClick = {
              knownIds = knownIds + activeCard.id
              reviewIds = reviewIds - activeCard.id
              currentIndex = (currentIndex + 1) % deckCards.size
            },
            colors = ButtonDefaults.buttonColors(containerColor = SuccessGreen),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
              .weight(1f)
              .height(48.dp)
              .testTag("flashcard_know_it_button")
          ) {
            Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Got It!", fontWeight = FontWeight.Bold)
          }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Previous / Next Controls
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
          horizontalArrangement = Arrangement.SpaceBetween
        ) {
          TextButton(
            enabled = currentIndex > 0,
            onClick = { currentIndex = (currentIndex - 1).coerceAtLeast(0) }
          ) {
            Text("← Previous")
          }
          TextButton(
            onClick = {
              knownIds = emptySet()
              reviewIds = emptySet()
              currentIndex = 0
            }
          ) {
            Text("Reset Deck")
          }
          TextButton(
            enabled = currentIndex < deckCards.lastIndex,
            onClick = { currentIndex = (currentIndex + 1).coerceAtMost(deckCards.lastIndex) }
          ) {
            Text("Next →")
          }
        }
      }
    }
  }

  if (showAiDialog && selectedCourse != null) {
    var focusTopic by remember { mutableStateOf("") }
    AlertDialog(
      onDismissRequest = { showAiDialog = false },
      title = { Text("Generate AI Flashcards", fontWeight = FontWeight.Bold) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(
            text = "Gemini AI will build 6 exam-ready flashcards grounded in ${selectedCourse.code} (${selectedCourse.title}).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
          )
          OutlinedTextField(
            value = focusTopic,
            onValueChange = { focusTopic = it.take(150) },
            label = { Text("Focus Topic (Optional)") },
            placeholder = { Text("e.g., Limits & L'Hopital's Rule, Midterm Prep") },
            singleLine = true,
            modifier = Modifier
              .fillMaxWidth()
              .testTag("ai_flashcard_topic_input")
          )
          if (!isOnline) {
            Text(
              text = "Connect to the internet to generate new AI flashcards.",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.error
            )
          }
        }
      },
      confirmButton = {
        Button(
          enabled = isOnline && !isGeneratingAiCards,
          onClick = {
            showAiDialog = false
            onGenerateAiDeck(selectedCourse, focusTopic.trim())
          },
          modifier = Modifier.testTag("confirm_generate_ai_flashcards_button")
        ) {
          Text("Generate 6 Cards")
        }
      },
      dismissButton = {
        TextButton(onClick = { showAiDialog = false }) {
          Text("Cancel")
        }
      }
    )
  }
}
