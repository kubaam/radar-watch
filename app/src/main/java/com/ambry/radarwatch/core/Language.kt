package com.ambry.radarwatch.core

enum class Language {
    /** Czech on phones set to Czech or Slovak, English on all others. */
    AUTO,
    CZECH,
    ENGLISH;

    fun isEnglish(phoneLanguage: String): Boolean = when (this) {
        AUTO -> phoneLanguage !in setOf("cs", "sk")
        CZECH -> false
        ENGLISH -> true
    }
}

object Texts {
    /** Set by the settings, which every part of the app opens first. */
    @Volatile var english = false
}

/** Both languages stand side by side in the code, so that none can be forgotten or go out of date alone. */
fun tr(czech: String, english: String): String = if (Texts.english) english else czech
