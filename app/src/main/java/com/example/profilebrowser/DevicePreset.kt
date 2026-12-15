package com.example.profilebrowser

import kotlinx.serialization.Serializable

/**
 * Devices a profile can be tested as. A preset changes the user agent, client hints, page width,
 * screen size, pixel density and touch support, like device mode in Chrome DevTools.
 * The names are saved with each profile, so don't rename them.
 *
 * Presets are for checking how a site behaves on a device. They don't disguise the real one:
 * canvas, WebGL, audio and fonts are untouched, and the changes are easy for a page to detect.
 */
@Serializable
enum class DevicePreset(
    val label: String,
    val group: Group,
    val browser: Browser = Browser.CHROME,
    /** Null means the real screen. */
    val screen: Screen? = null,
    private val system: String = "",
    val platform: String = "",
    private val jsPlatform: String = "",
    val model: String = "",
    val mobile: Boolean = false,
) {
    THIS_PHONE("This phone", Group.PHONE),
    PIXEL_8(
        "Pixel 8", Group.PHONE, Browser.CHROME, Screen(412, 915, 2.625),
        system = "Linux; Android 10; K", platform = "Android", jsPlatform = "Linux armv81", model = "Pixel 8", mobile = true,
    ),
    GALAXY_S24(
        "Galaxy S24", Group.PHONE, Browser.CHROME, Screen(360, 780, 3.0),
        system = "Linux; Android 10; K", platform = "Android", jsPlatform = "Linux armv81", model = "SM-S921B", mobile = true,
    ),
    ANDROID_BUDGET(
        "Budget Android phone", Group.PHONE, Browser.CHROME, Screen(360, 800, 2.0),
        system = "Linux; Android 10; K", platform = "Android", jsPlatform = "Linux armv81", model = "SM-A155F", mobile = true,
    ),
    ANDROID_SMALL(
        "Small Android phone", Group.PHONE, Browser.CHROME, Screen(320, 640, 2.0),
        system = "Linux; Android 10; K", platform = "Android", jsPlatform = "Linux armv81", model = "Android phone", mobile = true,
    ),
    IPHONE(
        "iPhone 16", Group.PHONE, Browser.SAFARI, Screen(393, 852, 3.0),
        system = "iPhone; CPU iPhone OS 18_5 like Mac OS X", platform = "iOS", jsPlatform = "iPhone", mobile = true,
    ),
    IPHONE_PRO_MAX(
        "iPhone 16 Pro Max", Group.PHONE, Browser.SAFARI, Screen(440, 956, 3.0),
        system = "iPhone; CPU iPhone OS 18_5 like Mac OS X", platform = "iOS", jsPlatform = "iPhone", mobile = true,
    ),
    IPHONE_SE(
        "iPhone SE", Group.PHONE, Browser.SAFARI, Screen(375, 667, 2.0),
        system = "iPhone; CPU iPhone OS 18_5 like Mac OS X", platform = "iOS", jsPlatform = "iPhone", mobile = true,
    ),
    GALAXY_TAB(
        "Galaxy Tab S9", Group.TABLET, Browser.CHROME, Screen(800, 1280, 2.0),
        system = "Linux; Android 10; K", platform = "Android", jsPlatform = "Linux armv81", model = "SM-X710",
    ),
    PIXEL_TABLET(
        "Pixel Tablet", Group.TABLET, Browser.CHROME, Screen(1280, 800, 2.0),
        system = "Linux; Android 10; K", platform = "Android", jsPlatform = "Linux armv81", model = "Pixel Tablet",
    ),
    IPAD(
        "iPad", Group.TABLET, Browser.SAFARI, Screen(820, 1180, 2.0),
        system = "Macintosh; Intel Mac OS X 10_15_7", platform = "iOS", jsPlatform = "MacIntel",
    ),
    IPAD_PRO(
        "iPad Pro", Group.TABLET, Browser.SAFARI, Screen(1024, 1366, 2.0),
        system = "Macintosh; Intel Mac OS X 10_15_7", platform = "iOS", jsPlatform = "MacIntel",
    ),
    WINDOWS_CHROME(
        "Windows laptop", Group.COMPUTER, Browser.CHROME, Screen(1366, 768, 1.0),
        system = "Windows NT 10.0; Win64; x64", platform = "Windows", jsPlatform = "Win32",
    ),
    WINDOWS_DESKTOP(
        "Windows desktop", Group.COMPUTER, Browser.CHROME, Screen(1920, 1080, 1.0),
        system = "Windows NT 10.0; Win64; x64", platform = "Windows", jsPlatform = "Win32",
    ),
    WINDOWS_EDGE(
        "Windows desktop", Group.COMPUTER, Browser.EDGE, Screen(1920, 1080, 1.0),
        system = "Windows NT 10.0; Win64; x64", platform = "Windows", jsPlatform = "Win32",
    ),
    WINDOWS_FIREFOX(
        "Windows desktop", Group.COMPUTER, Browser.FIREFOX, Screen(1920, 1080, 1.0),
        system = "Windows NT 10.0; Win64; x64", platform = "Windows", jsPlatform = "Win32",
    ),
    WINDOWS_LARGE(
        "Windows large monitor", Group.COMPUTER, Browser.CHROME, Screen(2560, 1440, 1.0),
        system = "Windows NT 10.0; Win64; x64", platform = "Windows", jsPlatform = "Win32",
    ),
    MAC_CHROME(
        "MacBook", Group.COMPUTER, Browser.CHROME, Screen(1440, 900, 2.0),
        system = "Macintosh; Intel Mac OS X 10_15_7", platform = "macOS", jsPlatform = "MacIntel",
    ),
    MAC_SAFARI(
        "MacBook", Group.COMPUTER, Browser.SAFARI, Screen(1440, 900, 2.0),
        system = "Macintosh; Intel Mac OS X 10_15_7", platform = "macOS", jsPlatform = "MacIntel",
    ),
    LINUX_CHROME(
        "Linux desktop", Group.COMPUTER, Browser.CHROME, Screen(1920, 1080, 1.0),
        system = "X11; Linux x86_64", platform = "Linux", jsPlatform = "Linux x86_64",
    ),
    CHROMEBOOK(
        "Chromebook", Group.COMPUTER, Browser.CHROME, Screen(1366, 768, 1.0),
        system = "X11; CrOS x86_64 14541.0.0", platform = "Chrome OS", jsPlatform = "Linux x86_64",
    );

    enum class Group(val label: String) {
        PHONE("Phones"),
        TABLET("Tablets"),
        COMPUTER("Computers"),
    }

    enum class Browser(val label: String) {
        CHROME("Chrome"),
        EDGE("Edge"),
        FIREFOX("Firefox"),
        SAFARI("Safari"),
    }

    /** Size in CSS pixels, and how many real pixels make up one of them. */
    class Screen(val width: Int, val height: Int, val density: Double)

    /** Short name for lists, such as "MacBook (Safari)". */
    val title: String get() = if (screen == null) label else "$label (${browser.label})"

    val detail: String
        get() = screen?.let { "${browser.label}, ${it.width} × ${it.height}" } ?: "No changes"

    private val touchPoints: Int get() = if (group == Group.COMPUTER) 0 else 5

    /** Client hints are a Chromium feature, so other browsers leave them alone. */
    val usesClientHints: Boolean
        get() = screen != null && (browser == Browser.CHROME || browser == Browser.EDGE)

    /** Returns null for the real device. [original] supplies the Chrome version in use. */
    fun userAgent(original: String): String? {
        if (screen == null) return null
        val phone = if (mobile) " Mobile" else ""
        val version = Regex("""Chrome/(\d+)""").find(original)?.groupValues?.get(1) ?: "140"
        val chrome = "Mozilla/5.0 ($system) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/$version.0.0.0$phone Safari/537.36"
        return when (browser) {
            Browser.CHROME -> chrome
            Browser.EDGE -> "$chrome Edg/$version.0.0.0"
            Browser.FIREFOX -> "Mozilla/5.0 ($system; rv:140.0) Gecko/20100101 Firefox/140.0"
            Browser.SAFARI -> "Mozilla/5.0 ($system) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.5" +
                (if (mobile) " Mobile/15E148 Safari/604.1" else " Safari/605.1.15")
        }
    }

    /** Runs before each page's own scripts. Reports the preset's screen and sets the page width. */
    fun pageScript(): String? = screen?.let {
        """
        (function () {
          function report(target, values) {
            Object.keys(values).forEach(function (name) {
              Object.defineProperty(target, name, {
                get: function () { return values[name]; }, configurable: true
              });
            });
          }
          report(Screen.prototype, {
            width: ${it.width}, height: ${it.height},
            availWidth: ${it.width}, availHeight: ${it.height}
          });
          report(window, { devicePixelRatio: ${it.density} });
          report(Navigator.prototype, { maxTouchPoints: $touchPoints, platform: '$jsPlatform' });

          if (window.top !== window) return;
          var wanted = 'width=${it.width}';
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
