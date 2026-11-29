package com.mindurset.app.data.local

/** Maximum lifetime (7 days) of an unsaved local form draft before it is discarded. */
const val DRAFT_MAX_AGE_MILLIS = 7L * 24 * 60 * 60 * 1000

/** Returns true when a draft timestamp is older than 7 days relative to [nowMillis]. */
fun isDraftExpired(updatedAtMillis: Long, nowMillis: Long): Boolean = nowMillis - updatedAtMillis > DRAFT_MAX_AGE_MILLIS
