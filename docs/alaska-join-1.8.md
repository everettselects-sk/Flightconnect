# Alaska reconnect correction, 1.8

Field report, December 7, 2026: with airplane mode on, Connect appears to try but never joins. Manual joining to the same aircraft network works. Earlier Alaska flights connected through the app.

Comparison with working 0.9: `suggestNetwork` called `addNetworkSuggestions` on every explicit Connect. Version 1.6 introduced `ReconnectProfiles.ensure`, which short-circuited when a retained profile existed. That branch could report a pending connection without submitting a new request. Profile existence is not association or a new connection request.

Correction: submit the identical persistent profile in place on each explicit Connect. Do not remove profiles, rotate MACs, reset radios, clear cookies or replace the two-tile interface. Keep exact association checking and the existing timeout/settings fallback. This preserves automatic platform selection; Android may still require its own approval and controls whether it joins. No new mandatory confirmation screen is added.

Tests cover repeated taps retaining one platform profile and a rejected resubmission not being masked by an existing profile. This is a code-level correction, not proof that passive suggestions will work on the reported aircraft. Onboard validation remains necessary: install over 1.7; airplane mode on and Wi-Fi enabled; tap Connect from a disconnected retained profile; confirm exact SSID association, portal and internet. Repeat after dropping Wi-Fi without forgetting the network.

## Build validation

December 7, 2026: `:app:testReleaseUnitTest :app:lintRelease :app:assembleRelease` succeeded. All 60 unit tests passed. Signed 1.8 APK has application ID `com.flightconnect.app`, version code 18 and the existing private release signer SHA-256 `8c2ea74d49d4847dbd761b4a125e736534ceb354f9864e4af193e53176dadaa4`. Live aircraft connection and in-place handset install remain unverified. Source: branch `fix/alaska-join`, code commit `ad0d9bfe9c2727d94c0264750c0126e671c1382c`.
