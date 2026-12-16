# Profile Browser

Android starter app for testing websites with separate browser profiles. Each profile has its own
cookies, site storage and cache, and can have its own proxy. Kotlin, Compose, Android 10+ (API 29).

## Run it

1. Open this folder in Android Studio and let Gradle sync.
2. Run the `app` configuration on a device with an up-to-date Android System WebView.
3. Run unit tests with `./gradlew test`.

Debug builds can be inspected from desktop Chrome at `chrome://inspect`.

**Status:** Android app with per-profile storage, proxy settings, tracker blocking, third-party-cookie restrictions, device presets and best-effort fingerprint controls. Presets are not complete browser or operating-system emulation.

## Releases and updates

Every push to `main` runs the tests, builds a signed APK and publishes it as a GitHub release.
The newest one is always at `releases/latest/download/ProfileBrowser.apk` in the repository.

The installed app looks for a newer release when it opens (at most every six hours), downloads it
and asks before installing. The repository must be public. These requests use the normal network,
not a profile's proxy.

Releases need two repository secrets (Settings > Secrets and variables > Actions):

- `KEYSTORE_BASE64`: the signing keystore, base64 encoded, with a key named `release`
- `KEYSTORE_PASSWORD`: its password

Keep a backup of the keystore. Without the same key, installed copies can't be updated.

## Check these first on a device

- Sign in to a site in profile A, then open it in B. B should be signed out.
- Open an IP-check page in a proxied profile, then in one without a proxy.
- Stop the proxy and reload. The page should fail, not load directly.
- Use a proxy that needs a username and password.
- Reset a profile, force-stop the app, reopen it, and confirm the old login is gone.

## How it fits together

| File | Job |
| --- | --- |
| `Models.kt` | Profiles, proxy settings, persistent per-profile privacy reports and saved data (pure Kotlin) |
| `DevicePreset.kt` | The list of devices a profile can be tested as; add your own here |
| `UrlInput.kt` | Turns address-bar text into a URL or a search |
| `SecureStore.kt` | Saves everything in one file encrypted with an Android Keystore key |
| `WebProfiles.kt` | WebView profiles, proxy switching, erasing old data |
| `TrackerProtection.kt` | Blocks requests to a conservative list of known advertising and analytics hosts |
| `BrowserSession.kt` | One open profile and its WebView |
| `AppLock.kt` | Fingerprint, face or phone PIN; relocks after 30 seconds away |
| `MainActivity.kt`, `Ui.kt` | Wiring and screens |

## Privacy protections in this build

- Requests to a conservative list of known advertising and analytics hosts are blocked inside each WebView session.
- Third-party cookies are disabled for the active WebView.
- HTTPS pages cannot load insecure HTTP subresources (mixed content is blocked).
- Android WebView Safe Browsing is enabled for known dangerous sites.
- Each profile continues to use its own WebView storage profile for cookies and site data.
- The privacy dashboard keeps lifetime tracker-block counts and observed tracker hosts separately for each profile, and can clear the active profile's cookies, website storage, cache and browsing history without deleting saved bookmarks.
- The privacy dashboard can inspect the User-Agent, platform, Client Hints, language, timezone, screen, device capabilities and WebGL renderer exposed to the active page. The last snapshot is saved per profile and can be compared from the profile list. This is a diagnostic snapshot, not proof of complete fingerprint resistance.
- These are practical privacy protections, not a claim of complete anonymity or fingerprint resistance. WebView does not expose the same extension APIs as desktop Chromium, and sites may still observe ordinary device/browser characteristics.

## Known limits

- **One profile open at a time, with multiple tabs inside that profile.** Tabs share that profile's cookies and storage. WebView's proxy setting covers the whole app.
- **Fingerprint comparison only compares saved JavaScript-visible readings.** Run the same diagnostic page in both profiles for a more meaningful comparison; it cannot prove full fingerprint separation.
- **Device presets are for compatibility testing, not privacy protection.** They change the user agent, client hints, page width,
  `screen` size, `devicePixelRatio`, touch points and `navigator.platform`. Canvas, WebGL, audio,
  fonts, language and time zone overrides only affect selected JavaScript-visible values and may be detectable, and so do CSS media queries for
  pointer type and pixel density. Every preset runs on Chromium, including Safari and Firefox,
  so check those browsers' rendering on a real device.
- **Google sign-in is blocked.** Google refuses OAuth in embedded WebViews. Test those flows in
  Chrome or a Custom Tab.
- **The proxy is not a privacy guarantee.** WebRTC may reveal the real IP address, local addresses
  can skip the proxy, and a closed profile's service worker could briefly outlive it.
- **SOCKS5 logins don't work** in WebView. Use an HTTP proxy for those.
- **Deleted data is erased on the next cold start** if the profile was used in the current run.
- Profile-specific bookmarks and browsing history are available alongside back/forward navigation and refresh. History is kept separately per profile and can be cleared from the History menu. The built-in download manager supports history, progress, pause/resume and cancel, with HTTP proxy and unauthenticated SOCKS5 support. HTTPS proxies and authenticated SOCKS5 downloads are not supported. Camera, microphone and location can be allowed independently per profile, subject to Android runtime permission. Notification and clipboard preferences are stored per profile, but WebView does not expose complete per-site controls for them.
- Plain `http://` is allowed so staging and LAN servers work.

## Before release

Google Play does not let apps update themselves, so remove `Updater.kt` and the
`REQUEST_INSTALL_PACKAGES` permission for a Play version.

Change `com.example.profilebrowser` to your own package name, replace the icon, set up signing and
code shrinking, and check Google Play's current target SDK requirement.


### Duplicate profiles

Use **Duplicate** on a profile to copy its configuration (device preset, fingerprint settings, start page and proxy) into a new profile. The duplicate receives a new profile ID and a fresh WebView storage ID, so it does not share cookies, logins, cache or site storage with the original. Bookmarks, history, tracker totals and fingerprint snapshots are intentionally not copied.


## Advanced profile tools

- **Temporary incognito profiles:** create from the profile list. Closing one clears its cookies, website storage, cache, history and temporary downloads. Any temporary profile left behind by a process restart is removed at the next launch.
- **Encrypted backup and restore:** use Backup or Restore on the profile list. Backups use PBKDF2-HMAC-SHA256 and AES-256-GCM with a password you choose. Profile configuration and bookmarks are included; browsing history is optional. Imported profiles receive new IDs and clean WebView storage.
- **Website permissions:** each profile stores separate camera, microphone, location, notification, clipboard and download preferences. Camera, microphone, location and download rules are enforced where Android WebView exposes the required controls. Notification and clipboard settings are stored, but WebView does not expose complete per-site controls for these capabilities.
- **Download manager:** history and progress are stored per profile, with pause, resume and cancel controls. HTTP proxy and unauthenticated SOCKS5 downloads use an explicit proxy connection and never fall back to direct traffic. HTTPS proxies and authenticated SOCKS5 downloads are not currently supported. Files are stored in the app-specific Downloads folder. A protected download resumed after restarting the app may need the user to sign in again.
- **Expanded fingerprint diagnostics:** adds canvas, WebGL vendor/renderer/capabilities, audio API availability, storage, screen, language, network and other JavaScript-visible signals to the saved profile comparison.

**Backup limitation:** Android WebView does not provide a supported API to export or restore cookies and origin storage. A backup therefore cannot restore website login sessions; it restores browser profile settings, bookmarks and optional visit history.

- **Per-website permissions:** camera, microphone and location can be allowed for an exact website origin from the Privacy dashboard. A capability must be enabled both in the profile-wide permission settings and for that exact origin. New origins are denied by default; rules include the scheme and non-default port, and do not apply to sibling subdomains. Android runtime permissions are still required.


## Saved browsing sessions

- Save the open tab collection under a name from the Sessions menu, then restore or delete it later.
- Each saved collection records tab URLs, titles, order and the active tab. Collections are stored separately inside their browser profile and included in encrypted profile backups.
- Up to 30 saved collections are kept per profile, and up to 30 tabs are restored from one collection.
- Restoring a collection recreates tabs inside the same profile, so existing cookies and website storage remain in that profile's WebView storage. A backup does **not** export cookies or guarantee that a website login will survive on another device.
- Only HTTP and HTTPS tab URLs are restored. Temporary incognito profiles and their saved sessions are removed when the app restarts.


## Automatic profile routing and custom tracker rules

- Profiles can claim domains from the profile editor. Enter comma-separated hostnames; subdomains are included.
- Opening a claimed website from the address bar or a page link switches to the assigned profile, keeping its WebView cookies, storage and proxy separate.
- If more than one profile claims the same domain, the first profile in the profile list wins. Avoid duplicate assignments.
- Each profile can maintain custom tracker block and allow lists. Allow rules take precedence over custom blocks and the built-in tracker list.
- Tracker rules are enforced only while tracker protection is enabled. These rules are domain-based and are not a substitute for a maintained filter-list engine.

Domain routing and tracker-rule changes are covered by the Android unit-test and debug-build workflow before merge.
