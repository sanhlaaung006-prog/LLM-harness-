package com.jarves.mh.runtime

import com.jarves.mh.model.ChatMessage

/**
 * Aggressive context compaction for long runs: compress, delete, and
 * summarize old messages to save tokens.
 *
 * Three tiers, applied in order whenever the estimated history exceeds
 * [COMPACT_THRESHOLD] of the token budget (or when forced):
 *
 * 1. **Delete tool outputs** — strip `workItems` (tool results, activity
 *    detail) from every message outside the recent keep-window. Tool output
 *    is usually the bulk of a long session's tokens.
 * 2. **Summarize** — fold everything older than the keep-window into one
 *    summary message, produced by the model itself ([summarizer]); falls
 *    back to an extractive summary when the model call fails.
 * 3. **Hard delete** — if still over budget, truncate the summary and strip
 *    tool outputs from the recent window as well.
 *
 * The recent window ([KEEP_RECENT] messages) always survives verbatim, so the
 * agent never loses the thread of the current task. Compaction runs before
 * each prompt and the compacted history is persisted, so long runs survive
 * restarts.
 */
object ContextCompactor {

    data class CompactionResult(
        val messages: List<ChatMessage>,
        val prunedToolOutputs: Int,
        val summarizedMessages: Int,
        val tokensBefore: Int,
        val tokensAfter: Int,
        val usedModelSummary: Boolean,
    )

    /** Messages kept verbatim at the tail of the history. */
    private const val KEEP_RECENT = 6
    private const val CHARS_PER_TOKEN = 4
    private const val MAX_TRANSCRIPT_CHARS = 24_000
    private const val MAX_SUMMARY_CHARS = 4_000
    private const val EXTRACTIVE_SNIPPET_CHARS = 150

    /** Compact once estimated usage passes this fraction of the budget. */
    const val COMPACT_THRESHOLD = 0.70

    const val SUMMARY_PREFIX =
        "⟦Earlier conversation compacted to save context. Summary of what happened before:⟧\n"

    /** Rough token estimate: ~4 chars per token across text and tool output. */
    fun estimateTokens(messages: List<ChatMessage>): Int = messages.sumOf { estimateTokens(it) }

    fun estimateTokens(message: ChatMessage): Int {
        val chars = message.text.length +
            message.workItems.sumOf { it.title.length + it.detail.length }
        return maxOf(1, chars / CHARS_PER_TOKEN)
    }

    fun formatTokens(tokens: Int): String =
        if (tokens >= 1000) "${tokens / 1000}k" else tokens.toString()

    /**
     * Compact [messages] when over budget (or when [force] is true).
     * Returns null when no compaction was needed/performed.
     * [summarizer] turns a transcript of old turns into a summary; null
     * means "model unavailable" and triggers the extractive fallback.
     */
    suspend fun compactIfNeeded(
        messages: List<ChatMessage>,
        budgetTokens: Int,
        force: Boolean = false,
        summarizer: suspend (String) -> String?,
    ): CompactionResult? {
        val before = estimateTokens(messages)
        if (!force && before <= (budgetTokens * COMPACT_THRESHOLD).toInt()) return null
        if (messages.size <= KEEP_RECENT + 1) return null

        // Tier 1: delete tool outputs outside the keep-window.
        var pruned = 0
        val prunedMessages = messages.mapIndexed { index, message ->
            if (index < messages.size - KEEP_RECENT && message.workItems.isNotEmpty()) {
                pruned++
                message.copy(workItems = emptyList())
            } else {
                message
            }
        }

        // Tier 2: summarize everything older than the keep-window.
        val split = prunedMessages.size - KEEP_RECENT
        val old = prunedMessages.subList(0, split)
        val recent = prunedMessages.subList(split, prunedMessages.size)
        // Never let a summarizer failure abort the prompt: fall back to the
        // offline extractive summary when the model call throws or returns null.
        val modelSummary = runCatching { summarizer(buildTranscript(old)) }.getOrNull()
        val summary = modelSummary?.takeIf { it.isNotBlank() } ?: extractiveSummary(old)
        var compacted = listOf(ChatMessage(fromUser = false, text = SUMMARY_PREFIX + summary)) + recent

        // Tier 3: hard delete — truncate the summary and strip recent tool
        // outputs too when still over budget.
        if (estimateTokens(compacted) > budgetTokens) {
            pruned += recent.count { it.workItems.isNotEmpty() }
            compacted = listOf(
                ChatMessage(
                    fromUser = false,
                    text = SUMMARY_PREFIX + summary.take(MAX_SUMMARY_CHARS),
                ),
            ) + recent.map { it.copy(workItems = emptyList()) }
        }

        return CompactionResult(
            messages = compacted,
            prunedToolOutputs = pruned,
            summarizedMessages = old.size,
            tokensBefore = before,
            tokensAfter = estimateTokens(compacted),
            usedModelSummary = modelSummary != null,
        )
    }

    private fun buildTranscript(messages: List<ChatMessage>): String = buildString {
        for (message in messages) {
            appendLine(if (message.fromUser) "User:" else "Assistant:")
            appendLine(message.text)
            appendLine()
            if (length > MAX_TRANSCRIPT_CHARS) break
        }
    }.take(MAX_TRANSCRIPT_CHARS)

    /** Offline fallback: first snippet of every old turn, in order. */
    private fun extractiveSummary(messages: List<ChatMessage>): String =
        messages.joinToString(separator = " · ") { message ->
            val who = if (message.fromUser) "User" else "Assistant"
            "$who: ${message.text.take(EXTRACTIVE_SNIPPET_CHARS).replace('\n', ' ')}"
        }.take(MAX_SUMMARY_CHARS)
}
