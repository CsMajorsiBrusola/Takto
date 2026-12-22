package com.takto.app.playback

internal class SleepTimerDeadline(private val elapsedRealtime: () -> Long) {
    var deadline: Long = 0
        private set

    fun set(minutes: Int): Boolean {
        if (minutes !in 0..60) return false
        deadline = if (minutes == 0) 0 else elapsedRealtime() + minutes * 60_000L
        return true
    }

    fun hasExpired() = deadline != 0L && elapsedRealtime() >= deadline
}

internal fun canRemoveQueueEntry(
    index: Int,
    current: Int,
    expectedCurrent: Int,
    expectedIds: List<String>?,
    size: Int,
    mediaIdAt: (Int) -> String,
    next: (Int) -> Int,
): Boolean {
    if (current !in 0 until size || current != expectedCurrent || index == current ||
        index !in 0 until size || expectedIds?.size != size ||
        expectedIds.indices.any { expectedIds[it] != mediaIdAt(it) }) return false
    var upcoming = next(current)
    repeat(size - 1) {
        if (upcoming !in 0 until size || upcoming == current) return false
        if (upcoming == index) return true
        upcoming = next(upcoming)
    }
    return false
}

/** Reorders occurrence indices in the upcoming slots while preserving other slots and the current item. */
internal fun reorderQueueOccurrences(
    order: List<Int>, upcoming: List<Int>, moving: Int, target: Int,
): List<Int>? {
    val from = upcoming.indexOf(moving)
    val to = upcoming.indexOf(target)
    if (from < 0 || to < 0 || from == to) return null
    val desired = upcoming.toMutableList()
    desired.add(to, desired.removeAt(from))
    val replacements = upcoming.zip(desired).toMap()
    return order.map { replacements[it] ?: it }
}
