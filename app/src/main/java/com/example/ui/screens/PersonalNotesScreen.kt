package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.firestore.model.FirestoreStudyNote
import com.example.data.local.model.CourseEntity
import com.example.ui.components.DetailTopBar

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PersonalNotesScreen(
  personalNotes: List<FirestoreStudyNote>,
  courses: List<CourseEntity>,
  isSaving: Boolean,
  onSaveNote: (noteId: String?, courseId: String, title: String, content: String, tags: List<String>, onDone: (Boolean) -> Unit) -> Unit,
  onDeleteNote: (String) -> Unit,
  onAskAiTutorWithNote: (FirestoreStudyNote, CourseEntity?) -> Unit,
  onBackClick: () -> Unit,
  modifier: Modifier = Modifier
) {
  var selectedCourseFilter by remember { mutableStateOf<String?>(null) }
  var searchQuery by remember { mutableStateOf("") }
  var showEditorDialog by remember { mutableStateOf(false) }
  var editingNote by remember { mutableStateOf<FirestoreStudyNote?>(null) }
  var pendingDeleteNote by remember { mutableStateOf<FirestoreStudyNote?>(null) }

  val filteredNotes = remember(personalNotes, selectedCourseFilter, searchQuery) {
    val q = searchQuery.trim()
    personalNotes.filter { note ->
      val matchesCourse = selectedCourseFilter == null || note.courseId == selectedCourseFilter
      val matchesQuery = q.isEmpty() ||
        note.title.contains(q, ignoreCase = true) ||
        note.content.contains(q, ignoreCase = true) ||
        note.tags.any { it.contains(q, ignoreCase = true) }
      matchesCourse && matchesQuery
    }
  }

  Scaffold(
    modifier = modifier
      .fillMaxSize()
      .testTag("personal_notes_screen"),
    topBar = {
      DetailTopBar(
        title = "My Study Notebook",
        subtitle = "${personalNotes.size} cloud-synced personal notes",
        onBackClick = onBackClick
      )
    },
    floatingActionButton = {
      FloatingActionButton(
        onClick = {
          editingNote = null
          showEditorDialog = true
        },
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        modifier = Modifier
          .navigationBarsPadding()
          .testTag("add_personal_note_fab")
      ) {
        Icon(Icons.Default.Add, contentDescription = "Add personal study note")
      }
    }
  ) { innerPadding ->
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
    ) {
      // Search Bar
      OutlinedTextField(
        value = searchQuery,
        onValueChange = { searchQuery = it.take(100) },
        placeholder = { Text("Search your personal notes or tags...") },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Search notes") },
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 10.dp)
          .testTag("personal_notes_search_input")
      )

      // Course Filter Chips
      LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(bottom = 8.dp)
      ) {
        item {
          FilterChip(
            selected = selectedCourseFilter == null,
            onClick = { selectedCourseFilter = null },
            label = { Text("All (${personalNotes.size})") }
          )
        }
        items(courses) { course ->
          val count = personalNotes.count { it.courseId == course.id }
          FilterChip(
            selected = selectedCourseFilter == course.id,
            onClick = {
              selectedCourseFilter = if (selectedCourseFilter == course.id) null else course.id
            },
            label = { Text(if (count > 0) "${course.code} ($count)" else course.code) }
          )
        }
      }

      if (filteredNotes.isEmpty()) {
        Box(
          modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
          contentAlignment = Alignment.Center
        ) {
          Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Surface(
              shape = RoundedCornerShape(24.dp),
              color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
              modifier = Modifier.size(72.dp)
            ) {
              Box(contentAlignment = Alignment.Center) {
                Icon(
                  imageVector = Icons.Default.EditNote,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(36.dp)
                )
              }
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(
              text = if (personalNotes.isEmpty()) "Your Personal Cloud Notebook" else "No matching notes",
              style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
              color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
              text = if (personalNotes.isEmpty()) {
                "Jot down class formulas, exam reminders, and summaries. Every note syncs automatically to your Google account across devices."
              } else {
                "Try another search keyword or clear your course filter."
              },
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (personalNotes.isEmpty()) {
              Spacer(modifier = Modifier.height(18.dp))
              Button(
                onClick = {
                  editingNote = null
                  showEditorDialog = true
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.testTag("empty_create_personal_note_button")
              ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Create First Note", fontWeight = FontWeight.Bold)
              }
            }
          }
        }
      } else {
        LazyColumn(
          modifier = Modifier.fillMaxSize(),
          contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
          items(filteredNotes, key = { it.id }) { note ->
            val course = courses.find { it.id == note.courseId }
            Card(
              shape = RoundedCornerShape(18.dp),
              colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
              elevation = CardDefaults.cardElevation(2.dp),
              border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)),
              modifier = Modifier
                .fillMaxWidth()
                .clickable {
                  editingNote = note
                  showEditorDialog = true
                }
                .testTag("personal_note_card_${note.id}")
            ) {
              Column(modifier = Modifier.padding(16.dp)) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                  ) {
                    Text(
                      text = course?.code ?: note.courseId.ifBlank { "GENERAL" },
                      style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                      color = MaterialTheme.colorScheme.onPrimaryContainer,
                      modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                  }
                  Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                      imageVector = Icons.Default.CloudDone,
                      contentDescription = "Synced to cloud",
                      tint = MaterialTheme.colorScheme.primary,
                      modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                      text = "Synced",
                      style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                  }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                  text = note.title,
                  style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                  color = MaterialTheme.colorScheme.onSurface
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                  text = note.content,
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 4,
                  overflow = TextOverflow.Ellipsis
                )

                if (note.tags.isNotEmpty()) {
                  Spacer(modifier = Modifier.height(10.dp))
                  FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                  ) {
                    note.tags.take(6).forEach { tag ->
                      Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
                      ) {
                        Text(
                          text = "#$tag",
                          style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                          color = MaterialTheme.colorScheme.onSecondaryContainer,
                          modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                      }
                    }
                  }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.End,
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  TextButton(
                    onClick = { onAskAiTutorWithNote(note, course) },
                    modifier = Modifier.testTag("personal_note_ai_button_${note.id}")
                  ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Ask AI", style = MaterialTheme.typography.labelMedium)
                  }
                  IconButton(
                    onClick = {
                      editingNote = note
                      showEditorDialog = true
                    },
                    modifier = Modifier.testTag("personal_note_edit_${note.id}")
                  ) {
                    Icon(
                      Icons.Default.Edit,
                      contentDescription = "Edit note",
                      tint = MaterialTheme.colorScheme.primary
                    )
                  }
                  IconButton(
                    onClick = { pendingDeleteNote = note },
                    modifier = Modifier.testTag("personal_note_delete_${note.id}")
                  ) {
                    Icon(
                      Icons.Default.Delete,
                      contentDescription = "Delete note",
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
  }

  if (showEditorDialog) {
    PersonalNoteEditorDialog(
      existingNote = editingNote,
      courses = courses,
      isSaving = isSaving,
      onDismiss = { showEditorDialog = false },
      onConfirm = { courseId, title, content, tags ->
        onSaveNote(editingNote?.id, courseId, title, content, tags) { ok ->
          if (ok) {
            showEditorDialog = false
          }
        }
      }
    )
  }

  pendingDeleteNote?.let { toDelete ->
    AlertDialog(
      onDismissRequest = { pendingDeleteNote = null },
      title = { Text("Delete Study Note?") },
      text = { Text("Remove \"${toDelete.title}\" from your cloud notebook? This cannot be undone.") },
      confirmButton = {
        Button(
          onClick = {
            onDeleteNote(toDelete.id)
            pendingDeleteNote = null
          }
        ) {
          Text("Delete")
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingDeleteNote = null }) {
          Text("Cancel")
        }
      }
    )
  }
}

@Composable
private fun PersonalNoteEditorDialog(
  existingNote: FirestoreStudyNote?,
  courses: List<CourseEntity>,
  isSaving: Boolean,
  onDismiss: () -> Unit,
  onConfirm: (courseId: String, title: String, content: String, tags: List<String>) -> Unit
) {
  var selectedCourseId by remember {
    mutableStateOf(existingNote?.courseId?.ifBlank { null } ?: courses.firstOrNull()?.id ?: "GENERAL")
  }
  var title by remember { mutableStateOf(existingNote?.title ?: "") }
  var content by remember { mutableStateOf(existingNote?.content ?: "") }
  var tagsText by remember { mutableStateOf(existingNote?.tags?.joinToString(", ") ?: "") }
  var validationError by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = { if (!isSaving) onDismiss() },
    title = {
      Text(
        text = if (existingNote == null) "New Personal Study Note" else "Edit Study Note",
        fontWeight = FontWeight.Bold
      )
    },
    text = {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
      ) {
        Text(
          text = "Course",
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          item {
            FilterChip(
              selected = selectedCourseId == "GENERAL",
              onClick = { selectedCourseId = "GENERAL" },
              label = { Text("General") }
            )
          }
          items(courses) { course ->
            FilterChip(
              selected = selectedCourseId == course.id,
              onClick = { selectedCourseId = course.id },
              label = { Text(course.code) }
            )
          }
        }

        OutlinedTextField(
          value = title,
          onValueChange = {
            title = it.take(200)
            validationError = null
          },
          label = { Text("Title") },
          placeholder = { Text("e.g., Integration by Parts Cheat Sheet") },
          singleLine = true,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("personal_note_title_input")
        )

        OutlinedTextField(
          value = content,
          onValueChange = {
            content = it.take(10_000)
            validationError = null
          },
          label = { Text("Study Notes & Formulas") },
          placeholder = { Text("Write key formulas, definitions, or exam reminders...") },
          minLines = 4,
          maxLines = 8,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("personal_note_content_input")
        )

        OutlinedTextField(
          value = tagsText,
          onValueChange = { tagsText = it.take(150) },
          label = { Text("Tags (comma separated)") },
          placeholder = { Text("midterm, formulas, chapter-2") },
          singleLine = true,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("personal_note_tags_input")
        )

        if (!validationError.isNullOrBlank()) {
          Text(
            text = validationError!!,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
          )
        }
      }
    },
    confirmButton = {
      Button(
        enabled = !isSaving,
        onClick = {
          if (title.trim().isEmpty()) {
            validationError = "Please enter a note title."
            return@Button
          }
          if (content.trim().isEmpty()) {
            validationError = "Please enter your note content."
            return@Button
          }
          val parsedTags = tagsText
            .split(",")
            .map { it.trim().removePrefix("#") }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(10)
          onConfirm(selectedCourseId, title.trim(), content.trim(), parsedTags)
        },
        modifier = Modifier.testTag("save_personal_note_button")
      ) {
        Text(if (isSaving) "Saving..." else "Save to Cloud")
      }
    },
    dismissButton = {
      TextButton(enabled = !isSaving, onClick = onDismiss) {
        Text("Cancel")
      }
    }
  )
}
