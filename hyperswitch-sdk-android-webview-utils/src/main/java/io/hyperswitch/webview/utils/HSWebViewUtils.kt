package io.hyperswitch.webview.utils

import androidx.annotation.RestrictTo
import java.net.URI
import java.util.Locale

@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
object HSWebViewUtils {
    /**
     * Whether a WebView (main frame or popup) may navigate to [url]: https, or `about:blank`.
     * Everything else (`javascript:`, `file:`, `intent:`, `http:`, custom app schemes) is refused.
     */
    @JvmStatic
    fun isAllowedNavigationUrl(url: String?): Boolean {
        if (url == null) return false
        if (url == "about:blank") return true
        // Scheme prefix only: WebView hands over URLs java.net.URI would reject (e.g. unencoded `|`).
        return url.regionMatches(0, "https://", 0, 8, ignoreCase = true)
    }

    /** Normalised `scheme://host[:port]` for https URLs without user info; null for anything else. */
    @JvmStatic
    fun httpsOrigin(value: String?): String? {
        if (value == null) return null
        return try {
            val uri = URI(value)
            val host = uri.host?.lowercase(Locale.ROOT) ?: return null
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            if (scheme != "https" || uri.rawUserInfo != null ||
                (uri.port != -1 && uri.port !in 1..65535)) return null
            val port = if (uri.port == -1 || uri.port == 443) "" else ":${uri.port}"
            "$scheme://$host$port"
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Whether [value] passes this module's URL rule; null is simply false. The rule itself lives in
     * [httpsOrigin], so a new check added there applies to both.
     */
    @JvmStatic
    fun validateHttpsUrl(value: String?): Boolean = httpsOrigin(value) != null

    fun jsonForScript(json: String): String =
        json.replace("<", "\\u003c")
            .replace("\u2028", "\\u2028")
            .replace("\u2029", "\\u2029")
}
