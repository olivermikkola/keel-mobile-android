package com.keelmobile.android.ui

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.keelmobile.android.data.AndroidKeystoreCredentialStore
import com.keelmobile.android.data.AndroidSqliteDb
import com.keelmobile.android.data.AndroidToolHost
import com.keelmobile.android.data.CarouselGallery
import com.keelmobile.android.data.SavedCarousel
import com.keelmobile.android.data.CredentialStore
import com.keelmobile.android.data.DecisionSession
import com.keelmobile.android.data.DecisionStore
import com.keelmobile.android.data.GitHubPublisher
import com.keelmobile.android.data.LibraryItem
import com.keelmobile.android.data.LocalFolderBridge
import com.keelmobile.android.data.McpHttpClient
import com.keelmobile.android.data.ModelLibraryManager
import com.keelmobile.android.data.ModelLibraryState
import com.keelmobile.android.data.PhotoAttachmentHelper
import com.keelmobile.android.data.RecallStore
import com.keelmobile.android.data.SavedMessage
import com.keelmobile.android.data.SavedTask
import com.keelmobile.android.data.ScheduledTaskStore
import com.keelmobile.android.data.TaskStore
import com.keelmobile.android.data.UserPreferences
import com.keelmobile.android.inference.AndroidDecisionEngine
import com.keelmobile.android.inference.DecisionEngine
import com.keelmobile.android.inference.AndroidLocalInference
import com.keelmobile.android.inference.BenchmarkSummary
import com.keelmobile.android.inference.LlamaNative
import com.keelmobile.harness.AgentLoop
import com.keelmobile.harness.AgentPrompt
import com.keelmobile.harness.AgentStepEvent
import com.keelmobile.harness.AppPreset
import com.keelmobile.harness.CarouselScript
import com.keelmobile.harness.ChatMode
import com.keelmobile.harness.ChatProject
import com.keelmobile.harness.CustomInstructions
import com.keelmobile.harness.DecisionDocument
import com.keelmobile.harness.DecisionModel
import com.keelmobile.harness.DecisionQuestion
import com.keelmobile.harness.FileView
import com.keelmobile.harness.GitHubPublishPlanner
import com.keelmobile.harness.HarnessMessage
import com.keelmobile.harness.InferenceCancellation
import com.keelmobile.harness.InferenceTelemetry
import com.keelmobile.harness.LocalGenerationRequest
import com.keelmobile.harness.LocalInferenceEngine
import com.keelmobile.harness.ModelPrompt
import com.keelmobile.harness.PromptMessage
import com.keelmobile.harness.ToolCallText
import com.keelmobile.harness.McpServerConfig
import com.keelmobile.harness.McpProtocol
import com.keelmobile.harness.DynamicToolSelector
import com.keelmobile.harness.ModelCatalog
import com.keelmobile.harness.MemoryFact
import com.keelmobile.harness.PendingApproval
import com.keelmobile.harness.ProposedEdit
import com.keelmobile.harness.ReadUrl
import com.keelmobile.harness.ScheduleInterval
import com.keelmobile.harness.ScheduledTask
import com.keelmobile.harness.SqlSandbox
import com.keelmobile.harness.TaskWorkspace
import com.keelmobile.harness.ThermalLevel
import com.keelmobile.harness.ThermalPolicy
import com.keelmobile.harness.UserMemory
import com.keelmobile.harness.VisionImage
import com.keelmobile.harness.WorkspaceChange
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.UUID

enum class KeelRoute {
    CHAT,
    MODELS,
    LIBRARY,
    PROJECTS,
    CAROUSELS,
    DECIDE,
    SCHEDULED,
    CUSTOMIZE,
    CONNECTIONS,
    ABOUT
}

data class PreviewPayload(
    val title: String,
    val path: String,
    val html: String,
    val rawText: String
)

data class PublishSheetState(
    val repository: String,
    val baseBranch: String,
    val baseCommitSha: String,
    val changes: List<WorkspaceChange>,
    val isPublishing: Boolean = false,
    val publishedUrl: String? = null,
    val error: String? = null
)

data class KeelUiState(
    val route: KeelRoute = KeelRoute.CHAT,
    val tasks: List<SavedTask> = emptyList(),
    val activeTaskId: String = "",
    val modelState: ModelLibraryState = ModelLibraryState(),
    val preferences: UserPreferences = UserPreferences(),
    val carousels: List<SavedCarousel> = emptyList(),
    val carouselSelection: String? = null,
    val carouselProgress: String? = null,
    val carouselError: String? = null,
    val decision: DecisionSession = DecisionSession(),
    val decisionAvailable: Boolean = true,
    val decisionProgress: String? = null,
    val decisionError: String? = null,
    val projects: List<ChatProject> = emptyList(),
    val projectsAvailable: Boolean = true,
    val openProjectId: String? = null,
    val connectors: List<McpServerConfig> = emptyList(),
    val mcpAuthenticated: Set<String> = emptySet(),
    val mcpLoading: Set<String> = emptySet(),
    val mcpStatus: Map<String, String> = emptyMap(),
    val libraryItems: List<LibraryItem> = emptyList(),
    val scheduledTasks: List<ScheduledTask> = emptyList(),
    val isGenerating: Boolean = false,
    val streamingReply: String = "",
    val liveSteps: List<AgentStepEvent> = emptyList(),
    val thinkingEnabled: Boolean = false,
    val pendingPhotos: List<VisionImage> = emptyList(),
    val pendingApproval: PendingApproval? = null,
    val preview: PreviewPayload? = null,
    val publishSheet: PublishSheetState? = null,
    val bannerMessage: String? = null,
    val lastTelemetry: InferenceTelemetry? = null,
    val isBenchmarking: Boolean = false,
    val lastBenchmark: BenchmarkSummary? = null,
    val deviceTotalRamBytes: Long = 8L * 1024 * 1024 * 1024,
    val deviceAvailableRamBytes: Long = 4L * 1024 * 1024 * 1024,
    val freeStorageBytes: Long = 32L * 1024 * 1024 * 1024,
    val vulkanGpuAvailable: Boolean = false,
    val hasGitHubToken: Boolean = false,
    val hasBraveKey: Boolean = false,
    val systemInfo: String = ""
) {
    val activeTask: SavedTask
        get() = tasks.firstOrNull { it.id == activeTaskId } ?: SavedTask(id = activeTaskId)

    val isStudioRunning: Boolean get() = carouselProgress != null || decisionProgress != null

    val activeProject: ChatProject?
        get() = projects.firstOrNull { it.id == activeTask.projectId }
}

class KeelController(
    private val taskStore: TaskStore,
    val modelLibrary: ModelLibraryManager,
    private val credentials: CredentialStore,
    private val engine: LocalInferenceEngine,
    private val totalRamBytes: Long,
    private val availableRamBytes: Long = totalRamBytes / 2,
    private val freeStorageBytes: Long = 32L * 1024 * 1024 * 1024,
    private val carouselGallery: CarouselGallery? = null,
    private val decisionStore: DecisionStore? = null,
    private val decisionEngine: DecisionEngine = AndroidDecisionEngine(),
    private val scheduledStore: ScheduledTaskStore? = null,
    private val onSyncSchedule: ((ScheduledTask) -> Unit)? = null,
    private val onCancelSchedule: ((String) -> Unit)? = null,
    private val localFolderBridge: LocalFolderBridge? = null,
    private val recallStore: RecallStore? = null,
    private val gitHubPublisher: GitHubPublisher = GitHubPublisher(credentials),
    private val onInferenceForegroundStatus: ((modelName: String, status: String, running: Boolean) -> Unit)? = null,
    private val mcpClient: McpHttpClient = McpHttpClient(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
) {
    private val _state = MutableStateFlow(KeelUiState())
    val state: StateFlow<KeelUiState> = _state.asStateFlow()

    private var activeCancellation: InferenceCancellation? = null
    private var activeJob: Job? = null
    private var carouselJob: Job? = null
    private var carouselCancellation: InferenceCancellation? = null
    private var decisionCancellation: InferenceCancellation? = null
    private var currentThermal = ThermalLevel.NOMINAL
    private var approvalDeferred: CompletableDeferred<Boolean>? = null
    private val activeWorkspaces = mutableMapOf<String, TaskWorkspace>()
    private val activeSqlSandboxes = mutableMapOf<String, SqlSandbox>()

    init {
        val loadedTasks = taskStore.loadTasks().ifEmpty { listOf(SavedTask()) }
        val prefs = taskStore.loadPreferences()
        val loadedProjects = runCatching { taskStore.loadProjects() }
        val loadedDecision = runCatching { decisionStore?.load() ?: DecisionSession() }
        if (engine is AndroidLocalInference) {
            engine.preferVulkanGpu = prefs.useVulkanGpu
        }
        _state.value = KeelUiState(
            tasks = loadedTasks,
            activeTaskId = loadedTasks.first().id,
            modelState = modelLibrary.state.value,
            preferences = prefs,
            projects = loadedProjects.getOrDefault(emptyList()),
            carousels = runCatching { carouselGallery?.load().orEmpty() }.getOrDefault(emptyList()),
            decision = loadedDecision.getOrDefault(DecisionSession()),
            decisionAvailable = loadedDecision.isSuccess,
            projectsAvailable = loadedProjects.isSuccess,
            connectors = taskStore.allConnectors(prefs),
            mcpAuthenticated = authenticatedConnectors(prefs),
            libraryItems = taskStore.buildLibraryIndex(loadedTasks),
            scheduledTasks = scheduledStore?.load().orEmpty(),
            deviceTotalRamBytes = totalRamBytes,
            deviceAvailableRamBytes = availableRamBytes,
            freeStorageBytes = freeStorageBytes,
            vulkanGpuAvailable = LlamaNative.safeHasGpuBackend(),
            hasGitHubToken = credentials.has(AndroidKeystoreCredentialStore.KEY_GITHUB_TOKEN),
            hasBraveKey = credentials.has(AndroidKeystoreCredentialStore.KEY_BRAVE_SEARCH),
            systemInfo = LlamaNative.safeSystemInfo()
        )

        scope.launch {
            modelLibrary.state.collect { ms ->
                _state.update { it.copy(modelState = ms) }
            }
        }
    }

    fun navigate(route: KeelRoute) {
        if (route != KeelRoute.CAROUSELS) stopCarousel()
        if (route != KeelRoute.DECIDE) stopDecide()
        if (route == KeelRoute.SCHEDULED && scheduledStore != null) {
            _state.update { it.copy(scheduledTasks = scheduledStore.load()) }
        }
        _state.update { it.copy(route = route, bannerMessage = null) }
    }

    fun dismissBanner() {
        _state.update { it.copy(bannerMessage = null) }
    }

    fun reportVoiceStatus(message: String?) {
        _state.update { it.copy(bannerMessage = message) }
    }

    fun toggleThinking() {
        _state.update { it.copy(thinkingEnabled = !it.thinkingEnabled) }
    }

    fun setUseVulkanGpu(enabled: Boolean) {
        if (engine is AndroidLocalInference) {
            engine.preferVulkanGpu = enabled
        }
        savePreferences(_state.value.preferences.copy(useVulkanGpu = enabled))
    }

    fun setMode(mode: ChatMode) {
        val task = _state.value.activeTask
        if (task.appPreset != null || task.repositoryName != null || task.localFolderUri != null) return
        updateTask(task.copy(mode = mode))
    }

    fun startNewChat(preset: AppPreset? = null, projectId: String? = null) {
        if (projectId != null && _state.value.projects.none { it.id == projectId }) return
        stopGeneration()
        val existingEmpty = _state.value.tasks.firstOrNull {
            it.messages.isEmpty() && it.appPreset == preset && it.repositoryName == null &&
                it.localFolderUri == null && it.projectId == projectId
        }
        if (existingEmpty != null) {
            _state.update { it.copy(activeTaskId = existingEmpty.id, route = KeelRoute.CHAT, pendingPhotos = emptyList()) }
            return
        }
        val fresh = SavedTask(
            title = preset?.title ?: "New chat",
            mode = if (preset != null) ChatMode.WORK else _state.value.activeTask.mode,
            appPreset = preset,
            projectId = projectId
        )
        val updated = (listOf(fresh) + _state.value.tasks).take(TaskStore.MAX_TASKS)
        persistTasks(updated, fresh.id)
        _state.update { it.copy(route = KeelRoute.CHAT, pendingPhotos = emptyList()) }
    }

    fun openProjects(projectId: String? = null) {
        _state.update { it.copy(route = KeelRoute.PROJECTS, openProjectId = projectId, bannerMessage = null) }
    }

    fun createProject(name: String) = changeProjects { projects ->
        require(projects.size < ChatProject.MAX_PROJECTS) { "You can have up to ${ChatProject.MAX_PROJECTS} projects." }
        val project = ChatProject(name = ChatProject.cleanName(name))
        val updated = listOf(project) + projects
        taskStore.saveProjects(updated)
        _state.update { it.copy(projects = updated, openProjectId = project.id) }
    }

    fun saveProject(id: String, name: String, instructions: String) = updateProject(id) {
        it.copy(name = ChatProject.cleanName(name), instructions = CustomInstructions.normalize(instructions))
    }

    fun importProjectFile(id: String, openStream: () -> InputStream?, displayName: () -> String) {
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val bytes = requireNotNull(openStream()) { "Could not open this file." }.use { stream ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val count = stream.read(buffer)
                            if (count < 0) break
                            require(output.size() + count <= ChatProject.MAX_FILE_BYTES) {
                                "Project files can hold up to 1 MB of text together."
                            }
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    }
                    val text = try {
                        Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
                    } catch (_: java.nio.charset.CharacterCodingException) {
                        throw IllegalArgumentException("Choose a UTF-8 text file.")
                    }
                    displayName() to text
                }
            }
            result.onSuccess { (name, text) -> updateProject(id) { it.withFile(name, text) } }
                .onFailure { failure -> _state.update { it.copy(bannerMessage = failure.message ?: "Could not import file.") } }
        }
    }

    fun removeProjectFile(id: String, name: String) = updateProject(id) { project ->
        project.copy(files = project.files.filterNot { it.name == name })
    }

    fun deleteProject(id: String) = changeProjects { projects ->
        val tasks = _state.value.tasks.map { if (it.projectId == id) it.copy(projectId = null) else it }
        persistTasks(tasks, _state.value.activeTaskId)
        val remaining = projects.filterNot { it.id == id }
        taskStore.saveProjects(remaining)
        _state.update { it.copy(projects = remaining, openProjectId = null) }
    }

    fun moveChatToProject(taskId: String, projectId: String?) {
        if (_state.value.isGenerating) return
        if (projectId != null && _state.value.projects.none { it.id == projectId }) return
        updateTaskById(taskId) { task ->
            if (task.localFolderUri != null || task.repositoryName != null || task.appPreset != null) task
            else task.copy(projectId = projectId)
        }
    }

    private fun updateProject(id: String, transform: (ChatProject) -> ChatProject) = changeProjects { projects ->
        require(projects.any { it.id == id }) { "This project is no longer available." }
        val updated = projects.map { if (it.id == id) transform(it) else it }
        taskStore.saveProjects(updated)
        _state.update { it.copy(projects = updated) }
    }

    private fun changeProjects(change: (List<ChatProject>) -> Unit) {
        try {
            check(_state.value.projectsAvailable) { "Keel could not open the saved projects." }
            check(!_state.value.isGenerating) { "Stop or finish the current reply before changing projects." }
            change(_state.value.projects)
            _state.update { it.copy(bannerMessage = null) }
        } catch (e: Exception) {
            _state.update { it.copy(bannerMessage = e.message ?: "Could not save projects.") }
        }
    }

    fun selectTask(taskId: String) {
        stopGeneration()
        val latest = taskStore.loadTasks().ifEmpty { _state.value.tasks }
        if (latest.any { it.id == taskId }) {
            _state.update {
                it.copy(
                    tasks = latest,
                    activeTaskId = taskId,
                    route = KeelRoute.CHAT,
                    pendingPhotos = emptyList()
                )
            }
        }
    }

    fun renameTask(taskId: String, newTitle: String) {
        val clean = newTitle.trim().take(80)
        if (clean.isEmpty()) return
        val updated = _state.value.tasks.map { if (it.id == taskId) it.copy(title = clean) else it }
        persistTasks(updated, _state.value.activeTaskId)
    }

    fun deleteTask(taskId: String) {
        if (_state.value.activeTaskId == taskId) stopGeneration()
        activeWorkspaces.remove(taskId)?.close()
        activeSqlSandboxes.remove(taskId)?.close()
        taskStore.deleteWorkspace(taskId)
        val remaining = _state.value.tasks.filterNot { it.id == taskId }.ifEmpty { listOf(SavedTask()) }
        val nextId = if (_state.value.activeTaskId == taskId) remaining.first().id else _state.value.activeTaskId
        persistTasks(remaining, nextId)
    }

    fun attachFile(name: String, content: String) {
        val task = _state.value.activeTask
        val cleanPath = TaskWorkspace.normalizePath(name) ?: "attached.txt"
        val ws = workspaceFor(task.id)
        try {
            ws.putTextFile(cleanPath, content)
        } catch (e: IllegalArgumentException) {
            _state.update { it.copy(bannerMessage = e.message) }
            return
        }
        val nextApplied = (task.appliedFilePaths + cleanPath).distinct()
        val notice = SavedMessage(role = "system_notice", text = "Attached $cleanPath (${content.length} chars) to this chat's workspace.")
        updateTask(task.copy(messages = task.messages + notice, appliedFilePaths = nextApplied))
    }

    fun attachPhoto(photo: VisionImage) {
        val cur = _state.value.pendingPhotos
        if (cur.size >= PhotoAttachmentHelper.MAX_PHOTOS_PER_TURN) {
            _state.update { it.copy(bannerMessage = "Up to ${PhotoAttachmentHelper.MAX_PHOTOS_PER_TURN} photos per message.") }
            return
        }
        val selected = _state.value.modelState.selectedModel
        val hint = if (selected.visionFile == null) {
            "Photo attached. Switch to LFM3 VL · 2B in Models to send photos to the local vision model."
        } else null
        _state.update { it.copy(pendingPhotos = cur + photo, bannerMessage = hint) }
    }

    fun removePendingPhoto(index: Int) {
        _state.update { st ->
            st.copy(pendingPhotos = st.pendingPhotos.filterIndexed { i, _ -> i != index })
        }
    }

    /**
     * Opens a real local Android folder (Storage Access Framework tree URI) into
     * a Work chat. Approved edits write straight back to the real files on storage!
     */
    fun openLocalFolder(treeUri: Uri) {
        val bridge = localFolderBridge ?: return
        scope.launch {
            try {
                val fresh = SavedTask(
                    title = "Folder workspace",
                    mode = ChatMode.WORK,
                    localFolderUri = treeUri.toString()
                )
                val ws = workspaceFor(fresh.id)
                val summary = bridge.importFolderIntoWorkspace(treeUri, ws)
                val notice = SavedMessage(
                    role = "system_notice",
                    text = "Opened local folder '${summary.folderName}' (${summary.importedFiles} text files loaded, ${summary.skippedFiles} skipped). Approved edits sync directly back to this folder."
                )
                val ready = fresh.copy(
                    title = summary.folderName,
                    localFolderName = summary.folderName,
                    messages = listOf(notice)
                )
                val updated = (listOf(ready) + _state.value.tasks).take(TaskStore.MAX_TASKS)
                persistTasks(updated, ready.id)
                _state.update { it.copy(route = KeelRoute.CHAT, bannerMessage = "Opened folder '${summary.folderName}' (${summary.importedFiles} files).") }
            } catch (e: Exception) {
                _state.update { it.copy(bannerMessage = e.message ?: "Could not open folder.") }
            }
        }
    }

    fun receiveSharedText(sharedText: String) {
        val clean = sharedText.trim()
        if (clean.isEmpty()) return
        val task = _state.value.activeTask
        val notice = SavedMessage(role = "system_notice", text = "Shared into Keel:\n$clean")
        updateTask(task.copy(messages = task.messages + notice))
        _state.update { it.copy(route = KeelRoute.CHAT, bannerMessage = "Received shared content. Ask Keel what to do with it.") }
    }

    fun exportActiveChatMarkdown(): PreviewPayload {
        val task = _state.value.activeTask
        val md = buildString {
            append("# ${task.title}\n\n")
            for (m in task.messages) {
                when (m.role) {
                    "user" -> append("## You\n\n${m.text}\n\n")
                    "assistant" -> append("## Keel\n\n${m.text}\n\n")
                    else -> append("> ${m.text}\n\n")
                }
            }
        }
        val safeName = task.title.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "chat" } + ".md"
        return PreviewPayload(safeName, safeName, FileView.renderMarkdown(task.title, md), md)
    }

    fun sendMessage(rawText: String) {
        val text = rawText.trim()
        if (text.isEmpty() || _state.value.isGenerating || _state.value.isStudioRunning) return

        val modelState = _state.value.modelState
        val selected = modelState.selectedModel
        if (selected.id !in modelState.installedIds) {
            _state.update {
                it.copy(bannerMessage = "Download ${selected.name} in Models first — Keel runs strictly on-device and never falls back to a cloud model.")
            }
            return
        }

        val photosToSend = _state.value.pendingPhotos
        if (photosToSend.isNotEmpty() && selected.visionFile == null) {
            _state.update {
                it.copy(bannerMessage = "${selected.name} is text-only. Switch to LFM3 VL · 2B in Models or remove the attached photo.")
            }
            return
        }

        val task = _state.value.activeTask
        val title = if (task.messages.isEmpty() && task.appPreset == null && task.localFolderName == null) text.take(42) else task.title
        val displayMsg = if (photosToSend.isNotEmpty()) "$text\n[${photosToSend.size} photo(s) attached]" else text
        val userMsg = SavedMessage(role = "user", text = displayMsg)
        val updatedTask = task.copy(
            title = title,
            messages = task.messages + userMsg,
            updatedAtMs = System.currentTimeMillis()
        )
        updateTask(updatedTask)

        val cancellation = InferenceCancellation()
        activeCancellation = cancellation
        _state.update {
            it.copy(
                isGenerating = true,
                streamingReply = "",
                liveSteps = emptyList(),
                pendingPhotos = emptyList(),
                bannerMessage = null
            )
        }
        onInferenceForegroundStatus?.invoke(selected.name, "Working locally…", true)

        activeJob = scope.launch {
            try {
                val ws = workspaceFor(updatedTask.id)
                val sql = sqlSandboxFor(updatedTask.id)
                val prefs = _state.value.preferences
                val isPlainChat = updatedTask.repositoryName == null &&
                    updatedTask.localFolderUri == null && updatedTask.appPreset == null
                val eligibleConnectors = if (isPlainChat) {
                    _state.value.connectors.filter { it.enabled }.map { server ->
                        server.copy(tools = server.tools.filterNot { it.toolName in prefs.disabledMcpTools })
                    }
                } else emptyList()
                val offered = DynamicToolSelector.select(text, eligibleConnectors.flatMap { it.tools.map { tool -> tool.schemaLine } })
                    .map(AgentPrompt::toolName).toSet()
                val enabledConnectors = eligibleConnectors.map { server ->
                    server.copy(tools = server.tools.filter { it.toolName in offered })
                }

                var systemPrompt = when {
                    updatedTask.repositoryName != null -> AgentPrompt.director(
                        name = updatedTask.repositoryName,
                        branch = updatedTask.repositoryBranch ?: "main",
                        map = ws.repoMap()
                    )
                    updatedTask.localFolderName != null -> AgentPrompt.director(
                        name = "local folder '${updatedTask.localFolderName}'",
                        branch = "local",
                        map = ws.repoMap()
                    )
                    else -> AgentPrompt.local(
                        app = updatedTask.appPreset,
                        mode = updatedTask.mode,
                        webSearch = _state.value.hasBraveKey,
                        connectors = enabledConnectors,
                        github = _state.value.hasGitHubToken,
                        memory = isPlainChat && prefs.memoryEnabled,
                        recall = "search" in modelState.installedIds
                    )
                }
                systemPrompt = CustomInstructions.apply(systemPrompt, prefs.customInstructions)
                if (isPlainChat) {
                    systemPrompt = UserMemory.apply(systemPrompt, prefs.memoryFacts, prefs.memoryEnabled)
                }

                _state.value.projects.firstOrNull { it.id == updatedTask.projectId }
                    ?.let { systemPrompt = it.applyToPrompt(systemPrompt) }

                val history = updatedTask.messages.filter {
                    it.role == "user" || it.role == "assistant" ||
                        (it.role == "system_notice" && it.text.startsWith("Shared into Keel:"))
                }
                    .map { m ->
                        HarnessMessage(
                            if (m.role == "assistant") HarnessMessage.Role.ASSISTANT else HarnessMessage.Role.USER,
                            m.text
                        )
                    }.toMutableList()

                val allowedUrls = ReadUrl.extractAllowedUrls(
                    updatedTask.messages.filter { it.role == "user" || it.role == "system_notice" }.map { it.text }
                ).toMutableSet()

                val turnTaskId = updatedTask.id
                val toolHost = AndroidToolHost(
                    credentials = credentials,
                    workspaceProvider = { ws },
                    onRepositoryOpened = { repo, branch, sha ->
                        updateTaskById(turnTaskId) { cur ->
                            cur.copy(repositoryName = repo, repositoryBranch = branch, repositoryCommitSha = sha)
                        }
                    },
                    onAskWebSearchApproval = { query ->
                        askApproval(PendingApproval.WebSearchQuery(UUID.randomUUID().toString(), query))
                    },
                    onAskMemoryApproval = { fact ->
                        val currentPrefs = _state.value.preferences
                        isPlainChat && currentPrefs.memoryEnabled &&
                            currentPrefs.memoryFacts.size < UserMemory.MAX_FACTS &&
                            currentPrefs.memoryFacts.none { it.text.equals(fact, ignoreCase = true) } &&
                            askApproval(PendingApproval.RememberFact(UUID.randomUUID().toString(), fact)) &&
                            _state.value.preferences.memoryEnabled && addMemoryFact(fact) == null
                    },
                    onRecall = { query ->
                        recallStore?.searchByMeaning(query, updatedTask.id, updatedTask.projectId)
                            ?: "Search by meaning is not installed."
                    },
                    onCallMcpTool = { name, args -> callConnector(enabledConnectors, name, args, cancellation) }
                )

                val projectorPath = selected.visionFile?.let { modelLibrary.assetFile(it).absolutePath }
                val loop = AgentLoop(engine, ws, sql, toolHost)
                val result = loop.runTurn(
                    model = selected,
                    modelPath = modelLibrary.modelFilePath(selected).absolutePath,
                    systemPrompt = systemPrompt,
                    history = history,
                    mode = updatedTask.mode,
                    thinking = _state.value.thinkingEnabled,
                    allowedUrls = allowedUrls,
                    cancellation = cancellation,
                    projectorPath = projectorPath,
                    pendingImages = photosToSend,
                    onStreamText = { partial ->
                        _state.update { it.copy(streamingReply = partial) }
                    },
                    onStep = { step ->
                        onInferenceForegroundStatus?.invoke(selected.name, step.label, true)
                        _state.update { it.copy(liveSteps = it.liveSteps + step) }
                    },
                    onProposal = { edit ->
                        updateTaskById(turnTaskId) { cur ->
                            cur.copy(pendingProposals = cur.pendingProposals + edit)
                        }
                    }
                )

                val replyText = result.finalReply.ifBlank {
                    if (result.stoppedByUser) "(Stopped)" else "(Done)"
                }
                val assistantMsg = SavedMessage(
                    role = "assistant",
                    text = replyText,
                    stepLabels = result.steps.map { it.label }
                )
                updateTaskById(turnTaskId) { latestTask ->
                    latestTask.copy(
                        messages = latestTask.messages + assistantMsg,
                        updatedAtMs = System.currentTimeMillis()
                    )
                }
                _state.update {
                    it.copy(
                        isGenerating = false,
                        streamingReply = "",
                        lastTelemetry = result.lastTelemetry
                    )
                }
            } catch (e: Exception) {
                val partial = _state.value.streamingReply.trim()
                if (partial.isNotEmpty()) {
                    updateTaskById(updatedTask.id) { latestTask ->
                        latestTask.copy(messages = latestTask.messages + SavedMessage(role = "assistant", text = partial))
                    }
                }
                _state.update {
                    it.copy(
                        isGenerating = false,
                        streamingReply = "",
                        bannerMessage = e.message ?: "Local inference stopped unexpectedly."
                    )
                }
            } finally {
                onInferenceForegroundStatus?.invoke(selected.name, "Done", false)
                activeCancellation = null
                activeJob = null
            }
        }
    }

    fun stopGeneration() {
        activeCancellation?.cancel()
        if (engine is AndroidLocalInference) engine.cancelActive()
        val deferred = approvalDeferred
        approvalDeferred = null
        onInferenceForegroundStatus?.invoke("", "", false)
        _state.update { it.copy(pendingApproval = null) }
        deferred?.complete(false)
    }

    fun resolvePendingApproval(id: String, approved: Boolean) {
        if (_state.value.pendingApproval?.id != id) return
        val deferred = approvalDeferred
        approvalDeferred = null
        _state.update { it.copy(pendingApproval = null) }
        deferred?.complete(approved)
    }

    private suspend fun askApproval(request: PendingApproval): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        approvalDeferred = deferred
        _state.update { it.copy(pendingApproval = request) }
        return try {
            deferred.await()
        } finally {
            if (approvalDeferred === deferred) {
                approvalDeferred = null
                _state.update { it.copy(pendingApproval = null) }
            }
        }
    }

    fun applyProposal(editId: String) {
        val task = _state.value.activeTask
        val proposal = task.pendingProposals.firstOrNull { it.id == editId } ?: return
        val ws = workspaceFor(task.id)
        try {
            ws.applyProposal(proposal)
            val remaining = task.pendingProposals.filterNot { it.id == editId }
            val nextApplied = when (proposal.operation) {
                com.keelmobile.harness.EditOperation.DELETE -> task.appliedFilePaths.filterNot { it == proposal.path }
                com.keelmobile.harness.EditOperation.RENAME ->
                    (task.appliedFilePaths.filterNot { it == proposal.path } + listOfNotNull(proposal.destinationPath)).distinct()
                else -> (task.appliedFilePaths + proposal.path).distinct()
            }
            updateTask(task.copy(pendingProposals = remaining, appliedFilePaths = nextApplied))

            // If this chat is backed by a real Android folder, write the approved edit straight back to storage!
            val folderUriStr = task.localFolderUri
            val bridge = localFolderBridge
            if (folderUriStr != null && bridge != null) {
                val finalContent = ws.readText(proposal.destinationPath ?: proposal.path)
                scope.launch {
                    val synced = bridge.writeApprovedChangeToFolder(Uri.parse(folderUriStr), proposal, finalContent)
                    _state.update {
                        it.copy(
                            bannerMessage = if (synced) "Applied ${proposal.path} and saved to '${task.localFolderName}'."
                            else "Applied ${proposal.path} in chat (could not write back to local folder)."
                        )
                    }
                }
            } else {
                _state.update { it.copy(bannerMessage = "Applied ${proposal.path}") }
            }
        } catch (e: Exception) {
            _state.update { it.copy(bannerMessage = e.message ?: "Could not apply proposal.") }
        }
    }

    fun discardProposal(editId: String) {
        val task = _state.value.activeTask
        updateTask(task.copy(pendingProposals = task.pendingProposals.filterNot { it.id == editId }))
    }

    fun previewProposal(edit: ProposedEdit) {
        val path = edit.destinationPath ?: edit.path
        val text = edit.newText ?: workspaceFor(_state.value.activeTaskId).readText(edit.path).orEmpty()
        openPreview(path, text, _state.value.activeTaskId)
    }

    fun previewLibraryFile(item: LibraryItem) {
        val ws = workspaceFor(item.taskId)
        val text = ws.readText(item.path) ?: return
        openPreview(item.path, text, item.taskId)
    }

    private fun openPreview(path: String, text: String, taskId: String) {
        val ext = path.substringAfterLast('.', "").lowercase()
        val html = when (ext) {
            "html", "htm" -> {
                val ws = workspaceFor(taskId)
                if (ws.readText(path) == text) FileView.renderHtmlPreview(path, ws)
                else """<meta http-equiv="Content-Security-Policy" content="${FileView.OFFLINE_CSP}">\n$text"""
            }
            "csv" -> FileView.renderCsv(path, text)
            "md" -> FileView.renderMarkdown(path, text)
            else -> FileView.renderMarkdown(path, "```\n$text\n```")
        }
        _state.update { it.copy(preview = PreviewPayload(path.substringAfterLast('/'), path, html, text)) }
    }

    fun closePreview() {
        _state.update { it.copy(preview = null) }
    }

    // --- GitHub Publish Sheet ---

    fun openPublishSheet() {
        val task = _state.value.activeTask
        val repo = task.repositoryName ?: return
        val branch = task.repositoryBranch ?: "main"
        val sha = task.repositoryCommitSha ?: return
        val changes = workspaceFor(task.id).diffAgainstBase()
        if (changes.isEmpty()) {
            _state.update { it.copy(bannerMessage = "Apply at least one proposed change before publishing to GitHub.") }
            return
        }
        _state.update {
            it.copy(publishSheet = PublishSheetState(repo, branch, sha, changes))
        }
    }

    fun closePublishSheet() {
        _state.update { it.copy(publishSheet = null) }
    }

    fun confirmPublishToGitHub(headBranch: String, commitMessage: String, prTitle: String) {
        val sheet = _state.value.publishSheet ?: return
        val plan = try {
            GitHubPublishPlanner.validate(
                repository = sheet.repository,
                baseBranch = sheet.baseBranch,
                baseCommitSha = sheet.baseCommitSha,
                headBranch = headBranch,
                commitMessage = commitMessage,
                prTitle = prTitle,
                changes = sheet.changes
            )
        } catch (e: Exception) {
            _state.update { it.copy(publishSheet = sheet.copy(error = e.message)) }
            return
        }

        _state.update { it.copy(publishSheet = sheet.copy(isPublishing = true, error = null)) }
        scope.launch {
            try {
                val res = gitHubPublisher.publishAndOpenPr(plan)
                _state.update {
                    it.copy(
                        publishSheet = sheet.copy(isPublishing = false, publishedUrl = res.pullRequestUrl),
                        bannerMessage = "Published branch ${res.branch} and opened Pull Request."
                    )
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(publishSheet = sheet.copy(isPublishing = false, error = e.message ?: "Publish failed."))
                }
            }
        }
    }

    // --- Unattended Scheduled Tasks (Android WorkManager) ---

    fun addScheduledTask(title: String, prompt: String, interval: ScheduleInterval) {
        val store = scheduledStore ?: return
        try {
            val (cleanTitle, cleanPrompt) = ScheduledTask.validate(title, prompt)
            val created = ScheduledTask(title = cleanTitle, prompt = cleanPrompt, interval = interval)
            val next = (listOf(created) + _state.value.scheduledTasks).take(ScheduledTask.MAX_SCHEDULED)
            store.save(next)
            onSyncSchedule?.invoke(created)
            _state.update { it.copy(scheduledTasks = next, bannerMessage = "Scheduled '${created.title}' (${interval.label}).") }
        } catch (e: Exception) {
            _state.update { it.copy(bannerMessage = e.message ?: "Could not add scheduled task.") }
        }
    }

    fun toggleScheduledTask(id: String, enabled: Boolean) {
        val store = scheduledStore ?: return
        val next = _state.value.scheduledTasks.map { if (it.id == id) it.copy(enabled = enabled) else it }
        store.save(next)
        next.firstOrNull { it.id == id }?.let { onSyncSchedule?.invoke(it) }
        _state.update { it.copy(scheduledTasks = next) }
    }

    fun deleteScheduledTask(id: String) {
        val store = scheduledStore ?: return
        onCancelSchedule?.invoke(id)
        val next = _state.value.scheduledTasks.filterNot { it.id == id }
        store.save(next)
        _state.update { it.copy(scheduledTasks = next) }
    }

    fun runScheduledTaskNow(id: String) {
        val sched = _state.value.scheduledTasks.firstOrNull { it.id == id } ?: return
        startNewChat(null)
        sendMessage(sched.prompt)
    }

    // --- On-Device Benchmark ---

    fun runSelectedModelBenchmark() {
        if (_state.value.isStudioRunning || _state.value.isBenchmarking || _state.value.isGenerating) return
        val selected = _state.value.modelState.selectedModel
        if (selected.id !in _state.value.modelState.installedIds) {
            _state.update { it.copy(bannerMessage = "Download ${selected.name} first to benchmark it.") }
            return
        }
        val localInf = engine as? AndroidLocalInference ?: return
        _state.update { it.copy(isBenchmarking = true, lastBenchmark = null) }
        scope.launch {
            try {
                val res = localInf.benchmarkModel(selected, modelLibrary.modelFilePath(selected).absolutePath)
                _state.update { it.copy(isBenchmarking = false, lastBenchmark = res) }
            } catch (e: Exception) {
                _state.update { it.copy(isBenchmarking = false, bannerMessage = e.message ?: "Benchmark failed.") }
            }
        }
    }

    // --- Preferences & Connections ---

    fun saveCustomInstructions(text: String) {
        val next = _state.value.preferences.copy(customInstructions = CustomInstructions.normalize(text))
        savePreferences(next)
    }

    fun setMemoryEnabled(enabled: Boolean) {
        savePreferences(_state.value.preferences.copy(memoryEnabled = enabled))
    }

    fun addMemoryFact(factText: String): String? {
        val clean = UserMemory.normalizeFact(factText) ?: return "Enter a short fact to remember."
        val prefs = _state.value.preferences
        if (prefs.memoryFacts.size >= UserMemory.MAX_FACTS) return "Memory is full. Forget a fact to add another."
        if (prefs.memoryFacts.any { it.text.equals(clean, ignoreCase = true) }) return "That fact is already saved."
        val fact = MemoryFact(UUID.randomUUID().toString(), clean, System.currentTimeMillis())
        savePreferences(prefs.copy(memoryFacts = listOf(fact) + prefs.memoryFacts))
        return null
    }

    fun forgetMemoryFact(id: String) {
        val next = _state.value.preferences.copy(
            memoryFacts = _state.value.preferences.memoryFacts.filterNot { it.id == id }
        )
        savePreferences(next)
    }

    fun clearAllMemory() {
        savePreferences(_state.value.preferences.copy(memoryFacts = emptyList()))
    }

    fun addConnector(name: String, endpoint: String): String? {
        val cleanName = name.trim().take(60)
        val url = McpHttpClient.publicEndpoint(endpoint) ?: return "Enter a public HTTPS endpoint without credentials or a query."
        if (cleanName.isEmpty()) return "Enter a connector name."
        val state = _state.value
        if (state.connectors.any { it.endpointUrl == url }) return "This endpoint is already listed."
        if (state.preferences.customConnectors.size >= 12) return "Remove a custom connector before adding another."
        val id = "custom" + UUID.randomUUID().toString().replace("-", "")
        savePreferences(
            state.preferences.copy(
                customConnectors = state.preferences.customConnectors + McpServerConfig(id, cleanName, url, requiresAuth = false)
            )
        )
        return null
    }

    fun removeConnector(id: String) {
        val prefs = _state.value.preferences
        if (prefs.customConnectors.none { it.id == id } || id in _state.value.mcpLoading) return
        credentials.remove(AndroidKeystoreCredentialStore.mcpTokenKey(id))
        _state.update { it.copy(mcpAuthenticated = it.mcpAuthenticated - id) }
        savePreferences(prefs.copy(
            customConnectors = prefs.customConnectors.filterNot { it.id == id },
            enabledConnectorIds = prefs.enabledConnectorIds - id,
            discoveredMcpTools = prefs.discoveredMcpTools - id,
            disabledMcpTools = prefs.disabledMcpTools.filterNot { it.startsWith("mcp_${id}_") }.toSet()
        ))
    }

    fun saveConnectorToken(id: String, raw: String) {
        if (id in _state.value.mcpLoading || _state.value.connectors.none { it.id == id }) return
        val token = raw.trim()
        if (token.isNotEmpty() && !McpHttpClient.isBearerToken(token)) {
            connectorStatus(id, "Enter a bearer token without spaces or line breaks.")
            return
        }
        try {
            val key = AndroidKeystoreCredentialStore.mcpTokenKey(id)
            credentials.put(key, token)
            _state.update {
                it.copy(mcpAuthenticated = if (credentials.has(key)) it.mcpAuthenticated + id else it.mcpAuthenticated - id)
            }
            val prefs = _state.value.preferences
            savePreferences(prefs.copy(
                enabledConnectorIds = prefs.enabledConnectorIds - id,
                discoveredMcpTools = prefs.discoveredMcpTools - id
            ))
            connectorStatus(id, if (token.isEmpty()) "Token removed." else "Token saved. Turn on the connector to find its tools.")
        } catch (_: Exception) {
            connectorStatus(id, "Could not save the token in Android Keystore.")
        }
    }

    fun toggleConnector(id: String) {
        val state = _state.value
        if (id in state.mcpLoading) return
        val prefs = state.preferences
        if (id in prefs.enabledConnectorIds) {
            savePreferences(prefs.copy(enabledConnectorIds = prefs.enabledConnectorIds - id))
            connectorStatus(id, null)
        } else {
            refreshConnector(id)
        }
    }

    fun refreshConnector(id: String) {
        val state = _state.value
        val server = state.connectors.firstOrNull { it.id == id } ?: return
        if (id in state.mcpLoading) return
        val token = credentials.get(AndroidKeystoreCredentialStore.mcpTokenKey(id))
        if (server.requiresAuth && token.isNullOrBlank()) {
            connectorStatus(id, "Add this service's bearer token to connect.")
            return
        }
        _state.update { it.copy(mcpLoading = it.mcpLoading + id, mcpStatus = it.mcpStatus - id) }
        scope.launch {
            try {
                val tools = mcpClient.discover(server, token)
                val latest = _state.value.preferences
                savePreferences(latest.copy(
                    enabledConnectorIds = latest.enabledConnectorIds + id,
                    discoveredMcpTools = latest.discoveredMcpTools + (id to tools)
                ))
                if (tools.isEmpty()) connectorStatus(id, "This service did not list any tools Keel can call.")
            } catch (e: Exception) {
                connectorStatus(id, e.message ?: "Could not load tools.")
            } finally {
                _state.update { it.copy(mcpLoading = it.mcpLoading - id) }
            }
        }
    }

    fun toggleConnectorTool(name: String) {
        if (_state.value.connectors.none { server -> server.tools.any { it.toolName == name } }) return
        val prefs = _state.value.preferences
        val disabled = prefs.disabledMcpTools
        savePreferences(prefs.copy(disabledMcpTools = if (name in disabled) disabled - name else disabled + name))
    }

    private fun authenticatedConnectors(prefs: UserPreferences): Set<String> =
        taskStore.allConnectors(prefs).mapNotNull { server ->
            server.id.takeIf { credentials.has(AndroidKeystoreCredentialStore.mcpTokenKey(it)) }
        }.toSet()

    private fun connectorStatus(id: String, message: String?) {
        _state.update { it.copy(mcpStatus = if (message == null) it.mcpStatus - id else it.mcpStatus + (id to message)) }
    }

    private suspend fun callConnector(
        offered: List<McpServerConfig>,
        name: String,
        argumentValues: Map<String, String>,
        cancellation: InferenceCancellation
    ): String {
        val server = offered.firstOrNull { entry -> entry.tools.any { it.toolName == name } }
            ?: error("That connector tool is unavailable in this chat.")
        val tool = server.tools.first { it.toolName == name }
        fun isEnabled(): Boolean {
            val state = _state.value
            return !cancellation.isCancelled && server.id !in state.mcpLoading &&
                name !in state.preferences.disabledMcpTools &&
                state.connectors.any { current ->
                    current.id == server.id && current.enabled && current.endpointUrl == server.endpointUrl && tool in current.tools
                }
        }
        check(isEnabled()) { "That connector tool is no longer available." }
        val tokenKey = AndroidKeystoreCredentialStore.mcpTokenKey(server.id)
        val token = credentials.get(tokenKey)
        val arguments = McpProtocol.arguments(tool, argumentValues)
        val approved = askApproval(PendingApproval.McpWriteCall(
            id = UUID.randomUUID().toString(),
            toolName = tool.remoteName,
            connector = server.name,
            endpoint = server.endpointUrl,
            arguments = arguments.toString()
        ))
        if (!approved) return "Connector call declined. No request was sent."
        check(isEnabled() && token == credentials.get(tokenKey)) { "The connector changed before the request was sent." }
        return mcpClient.call(server, token, tool, arguments)
    }

    fun saveGitHubToken(token: String) {
        credentials.put(AndroidKeystoreCredentialStore.KEY_GITHUB_TOKEN, token)
        _state.update {
            it.copy(
                hasGitHubToken = credentials.has(AndroidKeystoreCredentialStore.KEY_GITHUB_TOKEN),
                bannerMessage = if (token.isBlank()) "Disconnected GitHub." else "GitHub token saved in Android Keystore."
            )
        }
    }

    fun saveBraveKey(apiKey: String) {
        credentials.put(AndroidKeystoreCredentialStore.KEY_BRAVE_SEARCH, apiKey)
        _state.update {
            it.copy(
                hasBraveKey = credentials.has(AndroidKeystoreCredentialStore.KEY_BRAVE_SEARCH),
                bannerMessage = if (apiKey.isBlank()) "Removed Brave Search key." else "Brave Search key saved in Android Keystore."
            )
        }
    }

    fun importLocalModel(displayName: String, inputProvider: () -> InputStream) {
        scope.launch {
            try {
                val model = modelLibrary.importLocalStream(displayName, inputProvider)
                modelLibrary.selectModel(model.id)
                _state.update { it.copy(bannerMessage = "Imported ${model.name} and selected it.") }
            } catch (e: Exception) {
                _state.update { it.copy(bannerMessage = e.message ?: "Could not import GGUF file.") }
            }
        }
    }

    fun importHuggingFaceLink(url: String) {
        try {
            val model = modelLibrary.importFromHuggingFaceLink(url)
            _state.update { it.copy(bannerMessage = "Started downloading ${model.name}.") }
        } catch (e: Exception) {
            _state.update { it.copy(bannerMessage = e.message ?: "Invalid Hugging Face link.") }
        }
    }

    fun selectCarousel(id: String?) {
        _state.update { it.copy(carouselSelection = id, carouselError = null) }
    }

    fun carouselFile(item: SavedCarousel, index: Int) = carouselGallery?.image(item, index)

    fun deleteCarousel(id: String) {
        if (carouselJob != null) return
        val gallery = carouselGallery ?: return
        try {
            gallery.delete(id)
            _state.update { it.copy(carousels = gallery.load(), carouselSelection = null, carouselError = null) }
        } catch (_: Exception) {
            _state.update { it.copy(carouselError = "Could not remove the saved carousel.") }
        }
    }

    fun stopCarousel() {
        val cancellation = carouselCancellation ?: return
        cancellation.cancel()
        if (engine is AndroidLocalInference) engine.cancelActive()
    }

    fun createCarousel(context: Context, rawBrief: String, uris: List<Uri>) {
        val state = _state.value
        if (state.isStudioRunning || state.isGenerating || state.isBenchmarking) return
        val gallery = carouselGallery ?: return
        val brief = rawBrief.trim()
        val model = state.modelState.selectedModel
        val issue = when {
            ThermalPolicy.shouldStop(currentThermal) -> ThermalPolicy.userMessage(currentThermal)
            uris.size !in 1..CarouselScript.MAX_PHOTOS -> "Choose 1 to ${CarouselScript.MAX_PHOTOS} photos."
            brief.isEmpty() || brief.length > CarouselScript.MAX_BRIEF -> "Write a short brief for the carousel."
            model.id !in state.modelState.installedIds -> "Download ${model.name} in Models first."
            else -> null
        }
        if (issue != null) {
            _state.update { it.copy(carouselError = issue) }
            return
        }

        val cancellation = InferenceCancellation()
        carouselCancellation = cancellation
        _state.update { it.copy(carouselProgress = "Opening photos…", carouselError = null) }
        carouselJob = scope.launch {
            val photos = mutableListOf<Bitmap>()
            fun checkCancelled() {
                if (cancellation.isCancelled) throw CancellationException("Carousel stopped.")
            }

            try {
                for (uri in uris) {
                    checkCancelled()
                    photos += withContext(Dispatchers.IO) {
                        PhotoAttachmentHelper.decodeBitmap(context, uri, 1080) ?: error("Could not read one of the photos.")
                    }
                }
                val path = modelLibrary.modelFilePath(model).absolutePath
                val projector = model.visionFile?.let { modelLibrary.assetFile(it).absolutePath }
                suspend fun reply(system: String, user: String, limit: Int, images: List<VisionImage> = emptyList()): String {
                    checkCancelled()
                    val rendered = ModelPrompt.render(
                        family = model.family,
                        system = system,
                        messages = listOf(PromptMessage("user", user)),
                        imageCounts = if (images.isEmpty()) emptyList() else listOf(images.size)
                    )
                    val reply = StringBuilder()
                    engine.generate(
                        LocalGenerationRequest(model, path, rendered, limit, projectorPath = projector, images = images),
                        cancellation
                    ) { reply.append(it) }
                    checkCancelled()
                    return ToolCallText.visibleReply(reply.toString())
                }

                val notes = if (projector == null) emptyList() else photos.mapIndexed { index, photo ->
                    _state.update { it.copy(carouselProgress = "Looking at photo ${index + 1} of ${photos.size}…") }
                    val image = withContext(Dispatchers.Default) { PhotoAttachmentHelper.toVisionImage(photo) }
                    reply("Describe visible subjects and details in one short sentence.",
                        "What is in this photo?", 70, listOf(image))
                }
                _state.update { it.copy(carouselProgress = "Writing the slides…") }
                val copy = reply(CarouselScript.system(photos.size), CarouselScript.user(brief, notes), 96 + 56 * (photos.size + 2))
                val slides = CarouselScript.parse(copy, photos.size)
                _state.update { it.copy(carouselProgress = "Drawing the slides…") }
                val saved = withContext(Dispatchers.IO) { gallery.save(brief.take(80), slides, photos, ::checkCancelled) }
                _state.update { it.copy(carousels = listOf(saved) + it.carousels, carouselSelection = saved.id) }
            } catch (_: CancellationException) {
                _state.update { it.copy(carouselError = "Carousel stopped.") }
            } catch (e: Exception) {
                _state.update { it.copy(carouselError = e.message ?: "Could not make a carousel.") }
            } finally {
                photos.forEach(Bitmap::recycle)
                carouselCancellation = null
                carouselJob = null
                _state.update { it.copy(carouselProgress = null) }
            }
        }
    }

    fun addDecideDocument(title: String, text: String) = updateDecision { session ->
        require(session.documents.size < DecisionModel.MAX_DOCUMENTS) { "Remove a document first." }
        val clean = text.trim()
        require(clean.isNotEmpty() && clean.length <= DecisionModel.MAX_DOCUMENT_CHARS && '\u0000' !in clean) {
            "Use a text document up to ${DecisionModel.MAX_DOCUMENT_CHARS} characters."
        }
        session.copy(
            documents = session.documents + DecisionDocument(title.trim().take(80).ifBlank { "Pasted text" }, clean),
            results = emptyList()
        )
    }

    fun importDecideDocument(open: () -> Pair<String, InputStream?>) {
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val (title, stream) = open()
                    val input = requireNotNull(stream) { "Could not open the document." }
                    val reader = java.io.InputStreamReader(input, Charsets.UTF_8.newDecoder())
                    val buffer = CharArray(4096)
                    val content = StringBuilder()
                    reader.use {
                        while (true) {
                            val count = it.read(buffer)
                            if (count < 0) break
                            require(content.length + count <= DecisionModel.MAX_DOCUMENT_CHARS) { "This document is too long." }
                            content.append(buffer, 0, count)
                        }
                    }
                    title to content.toString().removePrefix("\uFEFF")
                }
            }
            result.onSuccess { (title, text) -> addDecideDocument(title, text) }
                .onFailure { failure -> _state.update { it.copy(decisionError = failure.message ?: "Could not read the text document.") } }
        }
    }

    fun removeDecideDocument(id: String) =
        updateDecision { it.copy(documents = it.documents.filterNot { document -> document.id == id }, results = emptyList()) }

    fun addDecideQuestion(question: DecisionQuestion) = updateDecision {
        require(it.questions.size < DecisionModel.MAX_QUESTIONS) { "Remove a question first." }
        question.validate()
        it.copy(questions = it.questions + question, results = emptyList())
    }

    fun removeDecideQuestion(id: String) =
        updateDecision { it.copy(questions = it.questions.filterNot { question -> question.id == id }, results = emptyList()) }

    private fun updateDecision(transform: (DecisionSession) -> DecisionSession) {
        if (decisionCancellation != null) return
        try {
            val state = _state.value
            check(state.decisionAvailable) { "Keel could not open the saved Decide session." }
            saveDecision(transform(state.decision))
        } catch (e: Exception) {
            _state.update { it.copy(decisionError = e.message ?: "Could not update Decide.") }
        }
    }

    private fun saveDecision(session: DecisionSession) {
        decisionStore?.save(session)
        _state.update { it.copy(decision = session, decisionError = null) }
    }

    fun runDecide(context: Context) {
        val state = _state.value
        if (state.isStudioRunning || state.isGenerating || state.isBenchmarking) return
        val model = ModelCatalog.decide
        val issue = when {
            !state.decisionAvailable -> "Keel could not open the saved Decide session."
            ThermalPolicy.shouldStop(currentThermal) -> ThermalPolicy.userMessage(currentThermal)
            model.id !in state.modelState.installedIds -> "Download ${model.name} in Models first."
            state.decision.documents.isEmpty() || state.decision.questions.isEmpty() -> "Add a document and a question."
            else -> null
        }
        if (issue != null) {
            _state.update { it.copy(decisionError = issue) }
            return
        }
        val cancellation = InferenceCancellation()
        decisionCancellation = cancellation
        _state.update { it.copy(decisionProgress = "Loading Decide…", decisionError = null) }
        scope.launch {
            try {
                if (engine is AndroidLocalInference) engine.unload()
                if (cancellation.isCancelled) throw CancellationException("Decide stopped.")
                val memory = ActivityManager.MemoryInfo()
                context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(memory)
                check(!memory.lowMemory && memory.availMem >= 3_900_000_000L) {
                    "Close other apps to free memory for the Decide model."
                }
                val results = decisionEngine.run(
                    modelLibrary.modelFilePath(model).absolutePath,
                    state.decision.documents,
                    state.decision.questions,
                    cancellation
                ) { message ->
                    _state.update { it.copy(decisionProgress = message) }
                }
                if (!cancellation.isCancelled) saveDecision(state.decision.copy(results = results))
            } catch (_: CancellationException) {
                _state.update { it.copy(decisionError = "Decide stopped.") }
            } catch (e: Exception) {
                _state.update { it.copy(decisionError = e.message ?: "Could not run Decide.") }
            } finally {
                decisionCancellation = null
                _state.update { it.copy(decisionProgress = null) }
            }
        }
    }

    fun stopDecide() {
        val cancellation = decisionCancellation ?: return
        cancellation.cancel()
        decisionEngine.cancel()
    }

    fun onMemoryPressure() {
        stopDecide()
        stopCarousel()
        stopGeneration()
        scope.launch {
            if (engine is AndroidLocalInference) engine.unload()
        }
        _state.update {
            it.copy(bannerMessage = "Memory is tight. Generation stopped and the model was unloaded cleanly.")
        }
    }

    fun onThermalStatusChanged(level: ThermalLevel) {
        currentThermal = level
        if (!ThermalPolicy.shouldStop(level)) return
        stopCarousel()
        stopDecide()
        stopGeneration()
        scope.launch {
            if (engine is AndroidLocalInference) engine.unload()
        }
        _state.update { it.copy(bannerMessage = ThermalPolicy.userMessage(level)) }
    }

    private fun workspaceFor(taskId: String): TaskWorkspace {
        val state = _state.value
        val projectId = state.tasks.firstOrNull { it.id == taskId }?.projectId
        return activeWorkspaces.getOrPut(taskId) { taskStore.openWorkspace(taskId) }
            .also { workspace -> workspace.mountProject(state.projects.firstOrNull { it.id == projectId }) }
    }

    private fun sqlSandboxFor(taskId: String): SqlSandbox =
        activeSqlSandboxes.getOrPut(taskId) { SqlSandbox(AndroidSqliteDb.openInMemory()) }

    private fun updateTask(updated: SavedTask) {
        val list = _state.value.tasks.map { if (it.id == updated.id) updated else it }
        persistTasks(list, _state.value.activeTaskId)
    }

    private fun updateTaskById(taskId: String, transform: (SavedTask) -> SavedTask) {
        val current = _state.value.tasks.firstOrNull { it.id == taskId } ?: return
        val updated = transform(current)
        val list = _state.value.tasks.map { if (it.id == taskId) updated else it }
        persistTasks(list, _state.value.activeTaskId)
    }

    private fun persistTasks(list: List<SavedTask>, activeId: String) {
        taskStore.saveTasks(list)
        _state.update {
            it.copy(
                tasks = list,
                activeTaskId = activeId,
                libraryItems = taskStore.buildLibraryIndex(list)
            )
        }
    }

    private fun savePreferences(prefs: UserPreferences) {
        taskStore.savePreferences(prefs)
        _state.update {
            it.copy(
                preferences = prefs,
                connectors = taskStore.allConnectors(prefs)
            )
        }
    }
}
