package com.keelmobile.harness

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class ProjectFile(val name: String, val text: String) {
    val path: String get() = "${ChatProject.FOLDER}/$name"
}

@Serializable
data class ChatProject(
    val name: String,
    val instructions: String = "",
    val files: List<ProjectFile> = emptyList(),
    val id: String = UUID.randomUUID().toString()
) {
    fun withFile(rawName: String, text: String): ChatProject {
        val name = TaskWorkspace.normalizePath(rawName)
        require(name != null && '/' !in name && name.length <= 255) { "Invalid project filename." }
        require('\u0000' !in text) { "Choose a UTF-8 text file." }
        require(files.none { it.name == name }) { "This project already has a file named $name." }
        require(files.size < MAX_FILES) { "A project can hold up to $MAX_FILES files." }
        require(files.sumOf { it.text.toByteArray().size } + text.toByteArray().size <= MAX_FILE_BYTES) {
            "Project files can hold up to 1 MB of text together."
        }
        return copy(files = files + ProjectFile(name, text))
    }

    fun applyToPrompt(system: String): String = buildString {
        append(system)
        append("\n\nThis chat is part of the project \"").append(AgentPrompt.defuseControlTokens(name)).append("\".")
        if (files.isNotEmpty()) {
            append(" Shared files are in project/ and are read-only. Use list_files and read_file to inspect them.")
        }
        if (instructions.isNotBlank()) append("\nProject instructions:\n").append(AgentPrompt.defuseControlTokens(instructions))
    }

    companion object {
        const val FOLDER = "project"
        const val MAX_PROJECTS = 50
        const val MAX_FILES = 10
        const val MAX_FILE_BYTES = 1_000_000
        const val MAX_NAME_CHARS = 60

        fun cleanName(raw: String): String {
            val name = raw.split(Regex("\\s+")).filter { it.isNotBlank() }.joinToString(" ")
            require(name.isNotEmpty() && name.length <= MAX_NAME_CHARS) {
                "Use a project name from 1 to $MAX_NAME_CHARS characters."
            }
            return name
        }
    }
}
