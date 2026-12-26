package com.example.player

import android.net.Uri

/**
 * What the website's own player would send along for the video now playing in HiOne: the site it is
 * on and the browser's name. Many video servers refuse a request without them. Only for the servers
 * of that one video and only in memory. Never cookies or logins; home servers keep theirs in
 * [RemoteStreamHeadersRegistry], which a website can't change.
 */
internal object WebVideoHeaders {
    @Volatile private var servers: Map<String, Map<String, String>> = emptyMap()

    /** Replaces the video before it. [stream] is an HLS or DASH video, which players fetch by script. */
    fun set(page: String, addresses: Collection<String>, userAgent: String, stream: Boolean) {
        val pageUri = Uri.parse(page)
        val site = origin(pageUri) ?: return
        servers = addresses.mapNotNull { origin(Uri.parse(it)) }.distinct().take(8).associateWith { server ->
            buildMap {
                if (userAgent.isNotBlank()) put("User-Agent", userAgent)
                // As browsers do: other servers learn the site but not the page, and an
                // unencrypted server learns nothing about an encrypted page.
                if (server == site) put("Referer", page.substringBefore('#'))
                else {
                    if (!(site.startsWith("https:") && server.startsWith("http:"))) put("Referer", "$site/")
                    if (stream) put("Origin", site)
                }
            }
        }
    }

    fun headersFor(uri: Uri): Map<String, String> = servers[origin(uri)].orEmpty()

    private fun origin(uri: Uri): String? {
        val scheme = uri.scheme?.lowercase()?.takeIf { it == "http" || it == "https" } ?: return null
        val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        val port = uri.port.takeUnless { it == -1 || it == (if (scheme == "https") 443 else 80) }
        return if (port == null) "$scheme://$host" else "$scheme://$host:$port"
    }
}
