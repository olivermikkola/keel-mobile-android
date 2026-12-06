package com.keelmobile.android.ui

import android.net.Uri
import android.provider.OpenableColumns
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
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import com.keelmobile.harness.DecisionKind
import com.keelmobile.harness.DecisionModel
import com.keelmobile.harness.DecisionQuestion
import com.keelmobile.harness.ModelCatalog
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DecideScreen(state: KeelUiState, controller: KeelController, onShare: (PreviewPayload) -> Unit) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val focus = LocalFocusManager.current
    val session = state.decision
    val busy = state.decisionProgress != null
    val editable = !busy && state.decisionAvailable
    val installed = ModelCatalog.decide.id in state.modelState.installedIds
    var pasting by rememberSaveable { mutableStateOf(false) }
    var documentText by rememberSaveable { mutableStateOf("") }
    var asking by rememberSaveable { mutableStateOf(false) }
    var questionText by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf(DecisionKind.YES_NO) }
    var optionText by rememberSaveable { mutableStateOf("") }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            controller.importDecideDocument {
                val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                } ?: "Text document"
                name to resolver.openInputStream(uri)
            }
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.imePadding()) {
            TopAppBar(
                title = { Text("Decide") },
                navigationIcon = {
                    IconButton(onClick = { controller.navigate(KeelRoute.CHAT) }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    Text("Ask the same questions about several text documents. The Decide model scores each option on this device.")
                    if (!installed) {
                        TextButton(onClick = { controller.navigate(KeelRoute.MODELS) }) { Text("Open Models") }
                    }
                    val status = state.decisionError ?: state.decisionProgress
                    status?.let {
                        Text(it, color = if (state.decisionError == null) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.error)
                    }
                }
                item {
                    Text("Documents", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(enabled = editable && session.documents.size < DecisionModel.MAX_DOCUMENTS, onClick = {
                            pickFile.launch(arrayOf("text/*", "application/json"))
                        }) { Text("Add text file") }
                        TextButton(enabled = editable && session.documents.size < DecisionModel.MAX_DOCUMENTS, onClick = {
                            pasting = !pasting
                        }) { Text(if (pasting) "Cancel paste" else "Paste text") }
                    }
                    if (pasting) {
                        OutlinedTextField(
                            documentText, { documentText = it.take(DecisionModel.MAX_DOCUMENT_CHARS) },
                            label = { Text("Document text") }, minLines = 3, maxLines = 7,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(enabled = editable && documentText.isNotBlank(), onClick = {
                            controller.addDecideDocument("Text ${session.documents.size + 1}", documentText)
                            focus.clearFocus()
                            documentText = ""
                            pasting = false
                        }) { Text("Add document") }
                    }
                }
                items(session.documents, key = { it.id }) { document ->
                    ListItem(
                        headlineContent = { Text(document.title) },
                        supportingContent = { Text("${document.text.length} characters") },
                        trailingContent = {
                            TextButton(enabled = editable, onClick = { controller.removeDecideDocument(document.id) }) {
                                Text("Remove")
                            }
                        }
                    )
                }
                item {
                    Text("Questions", style = MaterialTheme.typography.titleMedium)
                    TextButton(enabled = editable && session.questions.size < DecisionModel.MAX_QUESTIONS, onClick = {
                        asking = !asking
                    }) { Text(if (asking) "Cancel question" else "Add question") }
                    if (asking) {
                        OutlinedTextField(
                            questionText, { questionText = it.take(600) },
                            label = { Text("Question") }, modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            DecisionKind.entries.forEach { entry ->
                                FilterChip(selected = kind == entry, onClick = { kind = entry }, label = { Text(entry.title) })
                            }
                        }
                        if (kind != DecisionKind.YES_NO) {
                            OutlinedTextField(
                                optionText, { optionText = it.take(5400) },
                                label = { Text(if (kind == DecisionKind.SCALE) "One level per line, lowest first" else "One option per line") },
                                minLines = 3, maxLines = 7, modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Button(enabled = editable && questionText.isNotBlank(), onClick = {
                            val options = if (kind == DecisionKind.YES_NO) emptyList() else {
                                optionText.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
                            }
                            val question = DecisionQuestion(questionText.trim(), kind, options)
                            controller.addDecideQuestion(question)
                            if (controller.state.value.decisionError == null) {
                                focus.clearFocus()
                                asking = false
                                questionText = ""
                                optionText = ""
                            }
                        }) { Text("Save question") }
                    }
                }
                items(session.questions, key = { it.id }) { question ->
                    ListItem(
                        headlineContent = { Text(question.prompt) },
                        supportingContent = { Text(question.kind.title) },
                        trailingContent = {
                            TextButton(enabled = editable, onClick = { controller.removeDecideQuestion(question.id) }) {
                                Text("Remove")
                            }
                        }
                    )
                }
                item {
                    if (busy) TextButton(onClick = controller::stopDecide) { Text("Stop") }
                    else Button(
                        enabled = editable && installed && session.questions.isNotEmpty() &&
                            session.documents.isNotEmpty() && !state.isGenerating && !state.isStudioRunning,
                        onClick = { focus.clearFocus(); controller.runDecide(context.applicationContext) }
                    ) { Text("Run Decide") }
                }
                if (session.results.isNotEmpty()) {
                    item {
                        Text("Results", style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = {
                            onShare(PreviewPayload("decide-results.csv", "decide-results.csv", "", DecisionModel.csv(session.results)))
                        }) { Text("Share CSV") }
                    }
                    items(session.results) { result ->
                        ListItem(
                            headlineContent = { Text("${result.label} · ${(result.answer.confidence * 100).roundToInt()}%") },
                            supportingContent = {
                                val part = if (result.parts == 1) "" else " · part ${result.part} of ${result.parts}"
                                Text("${result.document}$part\n${result.question.prompt}")
                            }
                        )
                    }
                }
            }
        }
    }
}
