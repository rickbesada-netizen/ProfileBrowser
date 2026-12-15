package com.example.profilebrowser

import kotlinx.serialization.Serializable

/**
 * Devices a profile can be tested as. A preset changes the user agent, the matching client hints
 * and the page width, like device mode in Chrome DevTools. It is for checking layouts and
 * device-specific pages. It doesn't hide that the page is running in an Android WebView.
 */
@Serializable
enum class DevicePreset(
    val label: String,
    val detail: String,
    /** Page width in CSS pixels, or null to use the real screen. */
    val width: Int? = null,
    val platform: String = "Android",
    val model: String = "",
    val mobile: Boolean = false,
    private val browser: Browser = Browser.CHROME,
    private val system: String = "",
) {
    THIS_PHONE("This phone", "No changes"),
    PIXEL_8(
        "Pixel 8", "Chrome, 412 px wide", 412,
        model = "Pixel 8", mobile = true, system = "Linux; Android 10; K",
    ),
    GALAXY_S24(
        "Galaxy S24", "Chrome, 360 px wide", 360,
        model = "SM-S921B", mobile = true, system = "Linux; Android 10; K",
    ),
    GALAXY_TAB(
        "Galaxy Tab S9", "Chrome tablet, 800 px wide", 800,
        model = "SM-X710", system = "Linux; Android 10; K",
    ),
    IPHONE(
        "iPhone", "Safari, 393 px wide", 393, platform = "iOS", mobile = true,
        browser = Browser.SAFARI, system = "iPhone; CPU iPhone OS 18_5 like Mac OS X",
    ),
    IPAD(
        "iPad", "Safari, 820 px wide", 820, platform = "iOS",
        browser = Browser.SAFARI, system = "Macintosh; Intel Mac OS X 10_15_7",
    ),
    WINDOWS_CHROME(
        "Windows laptop", "Chrome, 1366 px wide", 1366, platform = "Windows",
        system = "Windows NT 10.0; Win64; x64",
    ),
    WINDOWS_EDGE(
        "Windows desktop", "Edge, 1920 px wide", 1920, platform = "Windows",
        browser = Browser.EDGE, system = "Windows NT 10.0; Win64; x64",
    ),
    MAC_CHROME(
        "MacBook", "Chrome, 1440 px wide", 1440, platform = "macOS",
        system = "Macintosh; Intel Mac OS X 10_15_7",
    );

    private enum class Browser { CHROME, EDGE, SAFARI }

    /** Client hints are a Chromium feature, so Safari presets leave them alone. */
    val usesClientHints: Boolean get() = width != null && browser != Browser.SAFARI

    /** Returns null for the real device. [original] supplies the Chrome version in use. */
    fun userAgent(original: String): String? {
        if (width == null) return null
        val phone = if (mobile) " Mobile" else ""
        val version = Regex("""Chrome/(\d+)""").find(original)?.groupValues?.get(1) ?: "140"
        val chrome = "Mozilla/5.0 ($system) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/$version.0.0.0$phone Safari/537.36"
        return when (browser) {
            Browser.CHROME -> chrome
            Browser.EDGE -> "$chrome Edg/$version.0.0.0"
            Browser.SAFARI -> "Mozilla/5.0 ($system) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.5" +
                (if (mobile) " Mobile/15E148 Safari/604.1" else " Safari/605.1.15")
        }
    }

    /** Runs before each page's own scripts and makes the page lay out at [width]. */
    fun viewportScript(): String? = width?.let {
        """
        (function () {
          if (window.top !== window) return;
          var wanted = 'width=$it';
          function apply() {
            var tags = document.querySelectorAll('meta[name="viewport" i]');
            if (!tags.length && document.head) {
              var tag = document.createElement('meta');
              tag.name = 'viewport';
              tag.content = wanted;
              document.head.appendChild(tag);
            }
            tags.forEach(function (tag) { if (tag.content !== wanted) tag.content = wanted; });
          }
          var observer = new MutationObserver(apply);
          observer.observe(document, { childList: true, subtree: true });
          window.addEventListener('load', function () { apply(); observer.disconnect(); });
        })();
        """.trimIndent()
    }
}
