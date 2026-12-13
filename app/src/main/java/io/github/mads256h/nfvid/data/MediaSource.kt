package io.github.mads256h.nfvid.data

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A user-added HTTP directory to browse. [url] always ends with `/`. */
data class MediaSource(val url: HttpUrl) {
    /** The last folder name in the URL, or the host for a server root. */
    val displayName: String
        get() = url.pathSegments.lastOrNull { it.isNotEmpty() } ?: url.host
}

/**
 * Parses what the user typed as a source URL. Adds `http://` when no scheme is
 * given, drops any query or fragment and makes the path end with `/` so that
 * relative links in the listing resolve against the directory itself.
 * Returns null for anything that is not an http(s) URL.
 */
fun parseSourceUrl(input: String): HttpUrl? {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return null
    val withScheme = if ("://" in trimmed) trimmed else "http://$trimmed"
    val url = withScheme.toHttpUrlOrNull() ?: return null
    return url.asDirectory()
}

/** This URL without query or fragment, with a path ending in `/`. */
fun HttpUrl.asDirectory(): HttpUrl {
    val builder = newBuilder().query(null).fragment(null)
    if (pathSegments.last().isNotEmpty()) builder.addPathSegment("")
    return builder.build()
}
