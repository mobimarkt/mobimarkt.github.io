package com.mobimarkt.contracts

import kotlinx.serialization.Serializable

// Self-reported planning data only. Never used as a store result or a release approval.
@Serializable
data class TaskAnswer(val fields: List<String> = emptyList(), val complete: Boolean = false)

typealias StoreAnswers = Map<String, Map<String, TaskAnswer>>

@Serializable
data class ReleaseDraft(val version: String, val notes: String = "", val answers: StoreAnswers = emptyMap())

@Serializable
data class PublishingPlan(
    val revision: Int = 0,
    val setup: StoreAnswers = emptyMap(),
    val releases: List<ReleaseDraft> = listOf(ReleaseDraft("1.0.0"))
) {
    fun valid(): Boolean {
        fun String.safeText(limit: Int) = length <= limit && none { it.isISOControl() && it !in "\n\r\t" }
        val taskId = Regex("[a-z][a-z0-9.-]{0,60}")
        fun StoreAnswers.validAnswers() = all { (store, entries) ->
            StoreCatalog.any { it.id == store } && entries.size <= 100 && entries.all { (id, answer) ->
                taskId.matches(id) && answer.fields.size <= 8 && answer.fields.all { it.safeText(4000) }
            }
        }
        return revision >= 0 && setup.validAnswers() && releases.size in 1..100 &&
            releases.distinctBy { it.version }.size == releases.size && releases.all {
                it.version.isNotBlank() && it.version.safeText(40) && it.notes.safeText(3000) && it.answers.validAnswers()
            }
    }
}
