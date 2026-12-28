package com.ambry.radarwatch.core

private const val MINUTE_MS = 60_000L

/** With a [tag] of the last download the source only answers "nothing new", so it is asked at every check, which comes each five minutes. A negative age comes from a clock that was ahead. */
fun isRefreshDue(ageMs: Long, tag: String?): Boolean = ageMs < 0 || ageMs > if (tag != null) 4 * MINUTE_MS else 60 * MINUTE_MS
