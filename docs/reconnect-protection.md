> Historical version notes. See [README](../README.md) for current 1.8 build 23 behavior and validation.

# TravelConnect 1.6: retain the connection identity

## Implemented behavior

Connect now targets the exact detected network with a fresh scan (30 seconds maximum age). Open and unambiguous OWE networks use an Android network suggestion. Password-protected, enterprise, mixed-security, unknown, or stale targets require user setup rather than guessing credentials or downgrading security.

On Android 12+ suggestions explicitly request RANDOMIZATION_PERSISTENT. Android 10/11 use the persistent default. Android retains the profile across activity restarts, phone restarts and in-place app updates. Matching persistent suggestions are reused when the public API lets the app inspect them. Android 12/12L cannot read the randomization setting through the public getter, so the same suggestion is updated in place. Android 10 treats an existing duplicate as pending rather than deleting it. No retry, scan, timeout, or lifecycle handler removes a suggestion, forgets a network, resets radios, or clears cookies.

Android controls user approval and association. Acceptance of a suggestion is not a successful connection. The app waits for the exact target on the physical Wi-Fi monitor, allows 30 seconds, and offers settings as an explicit fallback. Pending state survives activity recreation. The known airline page opens only after matching association; validated Wi-Fi skips sign-in entirely. Existing notifications, optional airplane mode and hotel support remain.

Airline portal launches use the normal browser's existing cookie store. The first resolvable default browser is retained per portal host for subsequent launches. If that browser is unavailable, the app offers Android sign-in/settings rather than silently switching cookie stores. When Android presents a browser chooser, its choice cannot be identified by this launch API and is not falsely recorded. No password, phone number, voucher, token, arbitrary redirect URL, or raw MAC is saved. Hotels retain Android's captive-portal flow; the app cannot preserve or read the system portal's private cookie store.

## Limits

This prevents app-requested MAC rotation and profile/session destruction. It does not guarantee that a carrier will never reject a phone number. Persistent randomization is already Android's default; the reported error alone does not establish its cause. Existing manually saved networks, OEM developer settings, system network selection, a user changing MAC mode, browser-data clearing, network resets, app uninstall, and provider-side expired/stuck sessions are outside the app's control. A newly created suggestion cannot copy a previous arbitrary MAC or take ownership of a manually saved network. The app cannot inspect whether the actual MAC stayed the same using ordinary app permissions.

Android 8/9 retain the settings fallback. On Android 10+ users may need to approve Wi-Fi control. If a user explicitly disconnects from a suggestion in system settings, Android may suppress autojoin until they reconnect in settings. The app does not bypass that decision.

## Validation

Automated tests cover repeated reconnects/app recreation against retained platform state, network-reset reconciliation, denied requests, stale or missing scans, multiple APs, conflicting security and wrong-network/unknown identity. Existing permission and Wi-Fi tracker tests still run. Release lint and APK package/signing checks are required.

Live acceptance still required: install as an update over private 1.5; connect and authorize on older onboard Wi-Fi; briefly drop Wi-Fi and reconnect without resetting the profile; repeat after force-stop and phone restart. Verify no new phone-number registration is needed while the provider session is valid, and compare the MAC in system network details. Repeat with cellular available, on both Samsung devices, and on Marriott/Westin and Hilton Wi-Fi. Check user rejection, scan age, browser unavailable, rotation and timeout fallbacks. No live success is claimed from unit tests.

## Sources checked December 4, 2026

- https://source.android.com/docs/core/connect/wifi-mac-randomization-behavior
- https://developer.android.com/reference/android/net/wifi/WifiNetworkSuggestion.Builder#setMacRandomizationSetting(int)
- https://developer.android.com/reference/android/net/wifi/WifiNetworkSuggestion#getMacRandomizationSetting()
- https://developer.android.com/reference/android/net/wifi/WifiManager#addNetworkSuggestions(java.util.List)
- https://developer.android.com/develop/connectivity/wifi/wifi-suggest
- https://developer.android.com/reference/android/net/wifi/WifiInfo#getMacAddress()
- https://developer.chrome.com/docs/android/custom-tabs (browser cookie sharing background; this build keeps the normal browser)
