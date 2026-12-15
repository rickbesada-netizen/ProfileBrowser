package com.example.profilebrowser

import java.net.URLEncoder

object UrlInput {
    private val hostPort = Regex("""^([A-Za-z0-9.-]+|\[[0-9A-Fa-f:.]+])(:\d{1,5})?([/?#].*)?$""")
    private val ipv4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

    /** Turns address-bar text into a URL: an address if it looks like one, otherwise a search. */
    fun toUrl(raw: String): String {
        val text = raw.trim()
        if (text.isEmpty()) return "about:blank"
        if (text == "about:blank" || isWeb(text)) return text

        val match = hostPort.find(text)
        if (match != null) {
            val host = match.groupValues[1]
            val hasPort = match.groupValues[2].isNotEmpty()
            val local = host == "localhost" || host.startsWith("[") || ipv4.matches(host)
            if (local) return "http://$text"
            if ('.' in host.trim('.') || hasPort) return "https://$text"
        }
        return "https://duckduckgo.com/?q=" + URLEncoder.encode(text, "UTF-8")
    }

    fun isWeb(url: String): Boolean =
        url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
}
