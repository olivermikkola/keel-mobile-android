package com.keelmobile.android.data

import android.util.AtomicFile
import com.keelmobile.harness.DecisionDocument
import com.keelmobile.harness.DecisionQuestion
import com.keelmobile.harness.DecisionResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class DecisionSession(
    val documents: List<DecisionDocument> = emptyList(),
    val questions: List<DecisionQuestion> = emptyList(),
    val results: List<DecisionResult> = emptyList()
)

class DecisionStore(path: File) {
    private val storage = AtomicFile(path)

    fun load(): DecisionSession =
        if (storage.baseFile.exists()) Json.decodeFromString(storage.readFully().toString(Charsets.UTF_8))
        else DecisionSession()

    fun save(session: DecisionSession) {
        val output = storage.startWrite()
        try {
            output.write(Json.encodeToString(session).toByteArray())
            storage.finishWrite(output)
        } catch (e: Exception) {
            storage.failWrite(output)
            throw e
        }
    }
}
