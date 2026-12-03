# Automatic Wi-Fi status and portal detection

## Scope

Beta 0.9 adds a passive connection-status card and one contextual Connect/Open Wi-Fi site action. Nearby scan results do not prove a connection or internet service. Only capabilities of the connected physical Wi-Fi network determine the displayed internet state. Cellular and VPN default routes are shown separately.

Supported exact airline SSIDs are Alaska (`Alaskawifi.com`, `Free WiFi at Alaskawifi.com`), Delta (`DeltaWiFi.com`), American (`aainflight.com`, `AA-Inflight`), and Southwest (`SouthwestWiFi`). Shared-provider names do not identify an airline. Unknown, hidden, or ambiguous names fall back to Wi-Fi settings (including the system sign-in controls). SSIDs are hints, not authenticated identities; no URL is constructed from an SSID.

The existing high-importance discovery notification, channel ID, permission flow, content intent, and Connect action remain. Copy now says a network was found rather than implying internet service is ready. Android still controls connection approval and portal launch.

This does not add background scanning, a foreground service, airline-app integration, automatic login, purchase, or radio/network resets. Discovery and the live card run while FlightConnect is visible. An existing posted notification can remain visible after leaving the app; sustained discovery while another app is open is not claimed.

## Automated checks

Run the repository's aggregate checks:

    gradle --no-daemon :app:testDebugUnitTest :app:lintDebug :app:assembleDebug

The new policy tests cover missing Wi-Fi, capability arrival, waiting/portal/online transitions without reconnecting, validation loss, old-network callback ordering, late manual-test results, lifecycle resets, ambiguous concurrent Wi-Fi networks, exact airline aliases, lookalike rejection, current-network precedence, shared providers, and stale notification targets. Existing startup-permission tests remain unchanged.

## Device checks still required

1. With airplane mode on, Wi-Fi enabled but not joined, open the app. It must show disconnected, discover the aircraft network, post the existing notification, and offer one Connect button.
2. Tap notification body and Connect action both with the activity open and after leaving it. Verify current scan revalidation, connection approval, and the successful portal path without an airline picker. Confirm high-importance pop-up behavior subject to the phone's notification settings and DND.
3. Join aircraft Wi-Fi before service is available. It must show connected with internet unconfirmed, not online or disconnected. Turn service on without reconnecting and verify the status updates.
4. With mobile data available as the default route, leave Wi-Fi unvalidated. The card must stay unconfirmed. A manual test must use the Wi-Fi Network rather than mobile data.
5. When a captive portal is detected, a known SSID must offer the matching airline site. An unknown SSID must open Wi-Fi settings for the system sign-in control. After login, return and confirm validated Wi-Fi state. The public Android SDK does not provide direct launching of its network-bound captive-portal app.
6. Verify known-airline fallback browser portal links with mobile data both on and off. A normal browser uses its own default route, so this fallback cannot guarantee access to an onboard-only portal while mobile remains default.
7. Verify the exact Alaska name `Free WiFi at AlaskaWiFi.com`, a known Delta name, a generic provider, hidden SSID permission, and two visible airline networks. Never infer an airline from a different nearby network.
8. On API 26–28, Connect must open Wi-Fi settings. On API 29–30, verify the legacy Wi-Fi SSID read. On API 31+, verify the location-aware callback after granting/revoking precise location and toggling device Location.
9. Rotate, background/resume, leave for a portal, deny permissions, and reconnect during a manual check. No stale positive result, callback leak, repeated settings prompt, or crash is acceptable.
10. Check the main button and status on narrow and foldable screens, large text, and work-managed devices. Open/close the diagnostics section repeatedly.

## Field report and proposed airplane-mode guidance (2026-11-16)

Status: project notes only; the proposed flow below is not implemented or device-validated.

Lonnie reported that FlightConnect worked again on an Alaska flight using the new Starlink Wi-Fi. Before connecting, the page opened by the app instructed him to enable airplane mode; connection worked after doing so. He observed the same requirement on his personal Samsung Fold and work Samsung S26+. This is a report from that flight and those two phones, not a verified requirement for every Alaska aircraft, Starlink installation, or airline.

### Proposed next-beta flow

- Add an **Airplane mode settings** action when the traveler needs this guidance. The action opens Android's airplane-mode settings (`Settings.ACTION_AIRPLANE_MODE_SETTINGS`); the traveler turns airplane mode on. Do not label it as a one-tap toggle or claim the app enabled it.
- On return to FlightConnect, check Wi-Fi state. If Wi-Fi is off, guide the traveler to turn it back on using the Wi-Fi panel/settings. Do not silently toggle radios or repeatedly open settings.
- Once Wi-Fi is enabled, resume the existing discovery and Connect/Open Wi-Fi site flow. Continue distinguishing “connected to aircraft Wi-Fi” from “internet service available”; joining a network alone does not prove internet access.
- Preserve the existing high-importance pop-up notifications, notification actions, permission flow, and direct portal path. These notifications remain a key product requirement.
- Handle unavailable or work-policy-restricted settings gracefully with clear manual instructions. Do not assume an Internet/Wi-Fi panel also exposes an airplane-mode control.

### Acceptance checks before release

Test on both the Samsung Fold and work Samsung S26+, including airplane mode initially off, Wi-Fi turned off by enabling airplane mode, Wi-Fi remaining enabled, return from settings, portal login, and successful reconnection. Confirm settings restrictions on the work phone, no repeated prompts, accurate internet status, and unchanged pop-up notification behavior. Repeat onboard when possible; record airline/network and results without generalizing this report into a universal requirement.

Android reference: https://developer.android.com/reference/android/provider/Settings#ACTION_AIRPLANE_MODE_SETTINGS

## Primary references

- Android network state and callback behavior: https://developer.android.com/develop/connectivity/network-ops/reading-network-state
- Android location-aware network callbacks: https://developer.android.com/reference/android/net/ConnectivityManager.NetworkCallback
- Wi-Fi-bound connections: https://developer.android.com/reference/android/net/Network
- Alaska network names and portal: https://www.alaskaair.com/content/travel-info/flight-experience/inflight-entertainment/wifi
- Delta network name and portal: https://www.delta.com/us/en/onboard/inflight-entertainment/onboard-wifi
- American network names: https://entertainment.aa.com/en/how-to-connect
- Southwest network and portal: https://mobile.southwest.com/inflight-entertainment-portal/

## TravelConnect 1.4: two independent controls

- Airplane mode off: Connect remains visible, even while an airline is detected. Onboard, follow crew instructions; use the separate Airplane mode button if needed. If airplane mode turns Wi-Fi off, Connect still opens Wi-Fi settings.
- Alaska: while not joined, Connect opens Android Wi-Fi settings. After joining the exact aircraft network, reopen TravelConnect and tap the airline website button. If no browser handler is available, use Android's sign-in or Wi-Fi settings.
- Marriott/Westin, Hilton, and an unrecognized guest network: select the network in Android Wi-Fi settings, then follow Android's system sign-in prompt if needed. A network name is only a label, not proof of ownership. No hotel URL is guessed. Check Wi-Fi-specific validation rather than falling back to mobile data.
- Multi-network, unavailable identity, or disabled Wi-Fi: verify the generic Connect control still opens Android Wi-Fi settings. Never open a nearby airline's page while joined to another network.
- Keep a working legacy install on a separate handset. The private 1.4 APK can update private 1.0/1.3, not builds with another signer.

## TravelConnect 1.5: current acceptance criteria (supersedes the 1.4 picker flow)

- Recognized unjoined airline/hotel: Connect submits that exact fresh network as an Android suggestion. No full Settings list on the normal path; allow Android's approval dialog. Show pending until exact association, with an explicit Settings fallback after rejection/timeout.
- Hotel names outside the brand hints: Choose a network inside TravelConnect, then use the same join flow. Confirm the name against the hotel's instructions. Credential-protected networks explicitly offer phone settings; do not send them as open networks.
- Already authenticated Wi-Fi: report online, do not force another sign-in. Airline portals must not open while on a different network, or only because cellular works.
- Airplane Mode remains a smaller optional shortcut. Help holds diagnostics. Check readability, scrolling and touch targets on Fold and S26+.
- Private-key signing and real handset update checks are required before distribution. CI's unsigned artifacts are for signing, not installation.
