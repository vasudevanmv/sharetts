package com.vasudevanmv.sharetts

object TimeEstimator {

    private const val WORDS_PER_MINUTE = 150

    /**
     * Estimated time to finish reading from [fromIndex] (inclusive) to the end
     * of [paragraphs], formatted as "Xm remaining" / "Xs remaining".
     */
    fun remainingLabel(paragraphs: List<String>, fromIndex: Int): String {
        if (paragraphs.isEmpty() || fromIndex >= paragraphs.size) return "0s remaining"

        var wordCount = 0
        for (i in fromIndex until paragraphs.size) {
            wordCount += paragraphs[i].trim().split(Regex("\\s+")).filter { it.isNotBlank() }.size
        }

        val totalSeconds = ((wordCount.toDouble() / WORDS_PER_MINUTE) * 60).toInt().coerceAtLeast(1)
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60

        return when {
            minutes >= 1 -> "${minutes}m remaining"
            else -> "${seconds}s remaining"
        }
    }
}
