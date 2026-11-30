package com.mindurset.app.domain.repository

import kotlinx.coroutines.flow.Flow

/**
 * Completion timestamps for the recent-effort grid, without exposing session content.
 *
 * Kept as an interface so a screen can be tested without Room: the effort grid counts completed
 * reframes and completed actions, and a test needs to state those counts directly.
 */
interface EffortCompletions {
    fun observeCompletionTimestamps(userId: String, since: Long): Flow<Pair<List<Long>, List<Long>>>
}
