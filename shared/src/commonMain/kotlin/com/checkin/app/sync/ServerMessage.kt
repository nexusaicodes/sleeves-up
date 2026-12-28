package com.checkin.app.sync

/**
 * What a refusal says to the user, as the server worded it: a problem document's `detail`, in the
 * [language] its reply's `Content-Language` names. It is shown as it is, never matched on or stored:
 * the code decides what the app does.
 */
data class ServerMessage(val text: String, val language: String) {

    /**
     * The words for a screen in [shown], a language tag, or null when they are in another language: one
     * switched since the call, or one the server does not write, which it answers in English. The app's
     * own text stands in.
     */
    fun textIn(shown: String): String? = text.takeIf { primary(language) == primary(shown) }

    companion object {
        /** The message of a reply's `detail` and `Content-Language`, or null when either says nothing. */
        fun of(detail: String?, contentLanguage: String?): ServerMessage? {
            val text = detail?.trim().orEmpty()
            val language = contentLanguage?.trim().orEmpty()
            return if (text.isEmpty() || language.isEmpty()) null else ServerMessage(text, language)
        }

        private fun primary(tag: String): String = tag.substringBefore('-').lowercase()
    }
}
