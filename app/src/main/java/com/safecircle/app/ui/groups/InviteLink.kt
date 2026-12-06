package com.safecircle.app.ui.groups

/**
 * Circle invite links: https://safecircle-fb7b7.web.app/join/<CODE>.
 * The page is served by Firebase Hosting (folder `public/`); with the app installed,
 * Android App Links open the app instead.
 */
object InviteLink {
    const val HOST = "safecircle-fb7b7.web.app"

    // Same alphabet as GroupRepository.newJoinCode(): no 0/O/1/I.
    private val pathPattern = Regex("^/join/([A-HJ-NP-Z2-9]{6})/?$", RegexOption.IGNORE_CASE)

    fun urlFor(code: String): String = "https://$HOST/join/${code.uppercase()}"

    fun shareText(groupName: String, code: String): String =
        "Join my SafeCircle \"$groupName\": ${urlFor(code)}\n(or enter code $code in the app)"

    /** The join code in a link's path such as "/join/AB23CD", or null if it isn't a valid invite. */
    fun codeFrom(path: String?): String? =
        path?.let { pathPattern.find(it)?.groupValues?.get(1)?.uppercase() }
}
