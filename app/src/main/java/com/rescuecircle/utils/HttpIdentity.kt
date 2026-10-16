package com.rescuecircle.utils

import com.rescuecircle.BuildConfig

/**
 * The User-Agent for requests to the free OpenStreetMap services. Their usage policies want the app
 * named and a way to reach whoever runs it, so the configured CONTACT_EMAIL (see app/build.gradle)
 * is added when there is one.
 */
object HttpIdentity {
    private const val BASE = "RescueCircle/1.0"

    /**
     * `RescueCircle/1.0 (Android emergency app; <[detail]>; contact: <contact>)`, leaving out the
     * parts that are empty. [contact] is cleaned first: it goes into an HTTP header, so line breaks
     * and parentheses are dropped.
     */
    fun userAgent(detail: String? = null, contact: String = BuildConfig.CONTACT_EMAIL): String {
        val cleaned = contact.filter { it >= ' ' && it != '\u007f' && it != '(' && it != ')' }.trim()
        val parts = listOfNotNull(
            "Android emergency app",
            detail?.takeIf { it.isNotBlank() },
            cleaned.takeIf { it.isNotEmpty() }?.let { "contact: $it" }
        )
        return "$BASE (${parts.joinToString("; ")})"
    }
}
