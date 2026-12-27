package com.ambry.radarwatch.core

private const val MINUTE_MS = 60_000L

/** With a [tag] of the last download the source only answers "nothing new", so it is asked at every check, which comes each five minutes. */
fun isRefreshDue(ageMs: Long, tag: String?): Boolean = ageMs > if (tag != null) 4 * MINUTE_MS else 60 * MINUTE_MS
