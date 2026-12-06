package com.keelmobile.android.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import com.keelmobile.harness.ChatProject
import com.keelmobile.harness.CustomInstructions

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectsScreen(state: KeelUiState, controller: KeelController) {
    val context = LocalContext.current
    val project = state.projects.firstOrNull { it.id == state.openProjectId }
    val editable = state.projectsAvailable && !state.isGenerating
    var creating by rememberSaveable { mutableStateOf(false) }
    var newName by rememberSaveable { mutableStateOf("") }
    var confirmDelete by rememberSaveable(project?.id) { mutableStateOf(false) }
    var importingInto by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val id = importingInto
        importingInto = null
        if (uri != null && id != null) {
            controller.importProjectFile(id, { context.contentResolver.openInputStream(uri) }) {
                context.contentResolver.query(
                    uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                } ?: "shared.txt"
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(Modifier.fillMaxSize().imePadding()) {
            TopAppBar(
                title = { Text(project?.name ?: "Projects", maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = {
                        if (project == null) controller.navigate(KeelRoute.CHAT) else controller.openProjects()
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val status = when {
                    !state.projectsAvailable -> "Keel could not open the saved projects."
                    state.bannerMessage != null -> state.bannerMessage
                    state.isGenerating -> "Finish the current reply to make changes."
                    else -> null
                }
                status?.let { item { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
                if (project == null) {
                    item {
                        Text("Share instructions and files across related chats.")
                        if (!creating) {
                            Button(enabled = editable, onClick = { newName = ""; creating = true }) { Text("New project") }
                        }
                    }
                    if (creating) {
                        item {
                            OutlinedTextField(newName, { newName = it.take(ChatProject.MAX_NAME_CHARS) },
                                label = { Text("Project name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(enabled = newName.isNotBlank() && editable, onClick = {
                                    controller.createProject(newName)
                                    creating = false
                                }) { Text("Create project") }
                                TextButton(onClick = { creating = false }) { Text("Cancel") }
                            }
                        }
                    }
                    items(state.projects, key = { it.id }) { row ->
                        TextButton(onClick = { controller.openProjects(row.id) }) { Text(row.name) }
                    }
                } else {
                    item {
                        Button(enabled = editable, onClick = { controller.startNewChat(projectId = project.id) }) {
                            Text("New project chat")
                        }
                        val chat = state.activeTask
                        if (chat.projectId != project.id && chat.appPreset == null &&
                            chat.localFolderUri == null && chat.repositoryName == null
                        ) {
                            TextButton(enabled = editable, onClick = { controller.moveChatToProject(chat.id, project.id) }) {
                                Text("Move current chat here")
                            }
                        }
                    }
                    items(state.tasks.filter { it.projectId == project.id }, key = { it.id }) { task ->
                        ListItem(
                            headlineContent = { TextButton(onClick = { controller.selectTask(task.id) }) { Text(task.title) } },
                            trailingContent = {
                                if (task.localFolderUri == null && task.repositoryName == null && task.appPreset == null) {
                                    TextButton(enabled = editable, onClick = { controller.moveChatToProject(task.id, null) }) {
                                        Text("Move out")
                                    }
                                }
                            }
                        )
                    }
                    item {
                        HorizontalDivider()
                        ProjectInstructions(project, editable) { name, instructions ->
                            controller.saveProject(project.id, name, instructions)
                        }
                    }
                    item {
                        Text("Shared files", style = MaterialTheme.typography.titleMedium)
                        Text("Chats in this project can read these files.")
                        TextButton(enabled = editable && project.files.size < ChatProject.MAX_FILES, onClick = {
                            importingInto = project.id
                            picker.launch(arrayOf("text/*", "application/json", "application/xml", "application/octet-stream"))
                        }) { Text("Add file") }
                    }
                    items(project.files, key = { it.name }) { file ->
                        ListItem(
                            headlineContent = { Text(file.name) },
                            trailingContent = {
                                TextButton(enabled = editable, onClick = { controller.removeProjectFile(project.id, file.name) }) {
                                    Text("Remove")
                                }
                            }
                        )
                    }
                    item {
                        TextButton(enabled = editable, onClick = { confirmDelete = true }) { Text("Delete project") }
                    }
                }
            }
        }
    }

    if (confirmDelete && project != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${project.name}?") },
            text = { Text("This removes the shared instructions and files. Its chats stay in your history.") },
            confirmButton = {
                TextButton(enabled = editable, onClick = {
                    controller.deleteProject(project.id)
                    confirmDelete = false
                }) { Text("Delete project") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun ProjectInstructions(project: ChatProject, editable: Boolean, onSave: (String, String) -> Unit) {
    val focus = LocalFocusManager.current
    var name by rememberSaveable(project.id, project.name) { mutableStateOf(project.name) }
    var instructions by rememberSaveable(project.id, project.instructions) { mutableStateOf(project.instructions) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(name, { name = it.take(ChatProject.MAX_NAME_CHARS) },
            singleLine = true, label = { Text("Project name") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(instructions, { instructions = it.take(CustomInstructions.MAX_CHARS) },
            minLines = 3, maxLines = 8, label = { Text("Shared instructions") }, modifier = Modifier.fillMaxWidth())
        Row {
            Button(
                enabled = editable && name.isNotBlank() && (name != project.name || instructions != project.instructions),
                onClick = { focus.clearFocus(); onSave(name, instructions) }
            ) { Text("Save project details") }
        }
    }
}
