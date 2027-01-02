package com.scrollguard.data

/**
 * Closed by "Delete all app data" before anything is erased, and never reopened in the same
 * process: [LocalDataEraser] ends with a restart into a fresh process (or, if deletion failed,
 * the user is told and the app restarts when they leave the dialog).
 *
 * Every background writer checks [writesAllowed] before it persists (engine usage counters and
 * snapshots, Sleep night and wallet, task operations, focus session state, reopen episodes, clock
 * anchor, usage history, informational notifications). Without this, an accessibility tick or an
 * alarm arriving during deletion could write old in-memory state back after the tables and
 * preference files were cleared.
 */
object DataDeletionGate {
    @Volatile private var closed = false

    val writesAllowed: Boolean get() = !closed

    /** Start of deletion. Idempotent. */
    fun close() { closed = true }

    /** Tests only: a JVM test process is reused across test classes. */
    internal fun resetForTest() { closed = false }
}
