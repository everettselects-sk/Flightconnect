# Travel Connect — Android 1.8 (build 24) + iPhone SE project

Android flight and hotel Wi-Fi companion. Package: `com.flightconnect.app`.

## Product requirements

Read this file and `docs/wifi-detection-test-plan.md`, `docs/reconnect-protection.md`, and `docs/tile-layout.md` before changing connection behavior. Historical notes describe earlier versions; the behavior below is current.

Keep the two square controls, **Connect Wi-Fi** and **Airplane Mode**, with transparent inactive tiles and green fill only for a confirmed physical connection. One Wi-Fi control handles flights, hotels and reconnects. Airplane mode remains a separate optional settings shortcut. Preserve the discovery notification and its Connect action.

Opening a browser sign-in page is a core function. Do not hide it behind an internet-validation check or an accepted-network-request flag. Use the same primary Wi-Fi box for connection and sign-in. It changes to Open Alaska sign-in (or hotel sign-in) when ready; do not make the user find a small portal link. The Wi-Fi box must remain tappable during a pending request and must reopen the known airline's page when Wi-Fi is already online. Browser launch is not a claim that Wi-Fi joined or that internet works.

Never remove/recreate profiles, forget a network, toggle radios, reset network settings, rotate MAC settings or clear cookies to recover a session. Do not introduce another signing key. Do not uninstall the existing app to test an update.

## Connection and sign-in behavior

1. While the app is foregrounded and setup is complete, scan for travel Wi-Fi. A single fresh compatible recognized network starts an automatic network suggestion. Retained Android profiles support subsequent platform autojoin. Ambiguous networks require an explicit selection. Requests are rate limited to once per target per minute, remain pending until actual association, and stop when the app is backgrounded. Existing retained profiles may still be selected by Android independently.
2. Android controls approval and association. A successful suggestion API return is never labeled connected. On Android 11+, tapping Connect while unjoined opens `ACTION_WIFI_ADD_NETWORKS` for that exact SSID, with its exact security, rather than the full settings list or an IoT/peer-only `WifiNetworkSpecifier` request. This native confirmation can require a user approval. Declining it suppresses further automatic attempts for that target until another explicit request. Wi-Fi settings remain an explicitly labeled fallback.
3. A fresh scan is checked on every connection attempt. A stale selection first requests a new scan and waits up to ten seconds. Open/OWE recognized networks support automatic requests. WPA2/WPA3 hotel passwords are accepted only after an explicit selection and are passed to Android; the app does not save them in its preferences or diagnostics. Enterprise, incompatible or conflicting security requires system setup. An in-app network list supports unfamiliar guest networks.
4. Confirmed airline association automatically opens the official sign-in page when internet is unvalidated. Manually joining and returning to the app works too. Automatic opening is deduplicated per physical network so returning from the browser does not reopen it in a loop. Already validated internet skips automatic sign-in; manual sign-in remains available.
5. The explicit airline action opens the official URL independently of incomplete association reports. It does not invent a URL from an SSID, mark a connection successful, choose a different Wi-Fi network or authenticate automatically. A nearby network name is not proof of association.
6. Airline sign-in uses the existing normal browser and its cookie store. A real saved browser is retained. Android resolver activities are not pinned as browsers, and the URL is launched directly instead of being rejected by a specific-URL `resolveActivity` preflight. An unavailable saved browser offers **Choose browser**. A browser advertising the public Custom Tabs SetNetwork capability receives the selected physical Wi-Fi network with the Custom Tabs request. Unsupported browsers use their normal route; airplane mode with Wi-Fi enabled avoids cellular routing on flights.
7. Hotel and generic captive Wi-Fi use a sign-in activity in its own app process. It validates and binds to the selected physical Wi-Fi network, probes Android's standard HTTP connectivity endpoint for the network's actual redirect or intercepted login HTML, and displays that page. It never invents a brand-specific hotel URL or routes the probe through cellular. WPA2/WPA3 guest networks can be provisioned from the in-app selection. TLS errors are not bypassed, file/content access is disabled, and hotel WebView cookies persist in the same hotel sign-in directory. Tap Done after signing in to request Android connectivity re-evaluation.
8. Plain HTTP is enabled to support captive-portal discovery and hotels that deliver their login page over HTTP. Hotel portal traffic is bound to that Wi-Fi, in a separate process. Airline browser sign-in URLs remain official HTTPS URLs. Credentials and portal query strings are not copied into diagnostic logs.

## MAC and session protection

On Android 12+, both automatic suggestions and explicit network confirmation request `RANDOMIZATION_PERSISTENT`. Android 10/11 use the persistent default. Repeated suggestions update in place. The app never reads/spoofs a raw MAC, removes a profile to retry, or clears browser/WebView cookies. Network identity and cookies therefore remain under their existing platform/browser ownership.

This cannot guarantee a provider session never expires, restore a MAC changed outside the app, copy the MAC of a separately saved profile, bypass a user's disabled autojoin setting, or force Android to associate. Verify actual address continuity in the handset's network details during field testing. A native saved-network confirmation may reuse an existing saved configuration; the platform owns that decision and its MAC.

## Build, tests and signing

Toolchain: JDK 17, Gradle 8.11.1, Android SDK/platform 35 and build tools 35.0.0.

```sh
gradle --no-daemon :app:testReleaseUnitTest :app:lintRelease :app:assembleRelease
```

Tests include policy tests, Android API tests with Robolectric API 35, and Compose UI tests that exercise actual Wi-Fi-box and browser-link actions. The Android test runtime is downloaded on first use. An unsigned release APK is produced by Gradle. Align and sign it using the existing permanent private key and alias `flightconnect-release`; passwords stay outside the repository. Verify package, version, and certificate before delivery.

Permanent signing certificate SHA-256:
`8c2ea74d49d4847dbd761b4a125e736534ceb354f9864e4af193e53176dadaa4`

Build 24 is above the previously delivered 1.6 restoration (22), so it can install as an update with that same key. Both the footer and diagnostic report show the generated version and build number.

## Verification boundaries

See `docs/1.8-build23-validation.md` for completed checks. Automated Android tests simulate framework behavior; they do not prove that Samsung Android 17 will associate on a specific aircraft or authenticate at a specific hotel. Live aircraft/hotel login, physical MAC continuity, and a handset in-place installation must be verified on a handset. Do not describe these as passed based only on compilation or unit tests.

## References checked during this repair

- https://developer.android.com/develop/connectivity/wifi/wifi-suggest
- https://developer.android.com/develop/connectivity/wifi/wifi-save-network-passpoint-config
- https://developer.android.com/reference/android/net/wifi/WifiNetworkSuggestion.Builder
- https://developer.android.com/reference/androidx/browser/customtabs/CustomTabsIntent.Builder#setNetwork(android.net.Network)
- https://developer.android.com/reference/androidx/browser/customtabs/CustomTabsService#CATEGORY_SET_NETWORK
- https://developer.android.com/about/versions/11/features/captive-portal
- https://source.android.com/docs/core/connect/wifi-mac-randomization-behavior

## iPhone SE

Native iOS project, platform limits and Mac build/install steps are documented in [ios/README.md](ios/README.md). Android build 24 implements the single-box sign-in action used by iOS.
