# TravelConnect 1.5 candidate

Reconstructed from public 1.2 base 4dbaa952d25fba4428957be46eed3b80139451bd plus the supplied private 1.4 source patch. Package remains com.flightconnect.app; version code 15.

Connect submits a WifiNetworkSuggestion for the exact SSID resolved against scans at most 30 seconds old. Android can require user approval and decides when to associate. Success submitting a suggestion does not mean connected. The app waits for exact physical Wi-Fi identity, displays pending status, and offers Settings explicitly after a 30-second timeout or rejection. Cellular/VPN validation cannot complete the join. It never changes radios.

Westin/Marriott, Hilton, and Hyatt detection remains. Other hotel names can be selected inside the app from fresh scans. Open and supported Enhanced Open networks use suggestions; secured/unsupported networks explicitly offer phone settings for credentials. Conflicting security advertisements for a name cannot silently downgrade to open.

After a confirmed airline connection, the known airline website opens while the app is foreground. Online networks do not force sign-in again. Hotels use Android's captive portal notification. There is no public third-party API to force-launch Android's captive portal system app; do not use hidden ConnectivityManager APIs or invent hotel URLs.

The home screen focuses on the detected/connected network, one main action, progress, and status. Airplane Mode is optional. Help contains diagnostics, Wi-Fi-only tests, recovery, and log sharing.

## Signing and distribution

CI validates release tests/lint/build and retains an **unsigned** APK for the permanent signer. It no longer auto-publishes fresh-runner debug APKs. No release is published by this change.

Use scripts/sign-release.sh with the recovered permanent keystore and a privately supplied environment password. It verifies the certificate before signing. Never put passwords or keys into source control. The supplied encrypted backup does not include its password.

Before distributing, inspect the installed version and certificate. Private codes 11/13/14 have the documented permanent certificate; the installed public 1.1 certificate remains unknown. A higher code and matching signer are necessary for updates. Do not uninstall or create another key to work around a mismatch.

## Required handset checks

- Airline: unjoined exact SSID, approval prompt, association, portal; already online skips sign-in.
- Hotel: Westin/Marriott, Hilton, and an unfamiliar hotel with Airplane Mode off; Android sign-in followed by physical Wi-Fi validation.
- Stale scans, multiple candidates, unsupported security, denied Wi-Fi control, rejected approval, timeout, Wi-Fi off, wrong-network association, background/resume, and rotation while pending.
- In-place update over a prior permanent-key private build with data retained using adb install -r on an authorized device. Public 1.1 needs its actual certificate checked separately.

## Verification in this workspace

- Gradle 8.11.1, JDK 17, Android SDK 35 / build tools 35.0.0.
- `:app:testReleaseUnitTest :app:lintRelease :app:assembleRelease` succeeded.
- 58 unit tests passed; no failures/errors/skips. Release lint: 0 errors, 12 warnings (dependency/icon/API-style recommendations).
- Unsigned APK metadata verified: com.flightconnect.app, versionName 1.5, versionCode 15.
- Unsigned APK SHA-256: 9f536f615a1c71dc762c734a51c2cd2e7f63e10e4225a819b6fbb84d522862e5.
- Signing script shell syntax and git diff whitespace checks passed.
- No connected handset was available. Live association, hotel sign-in, visual handset review, and in-place installation remain unverified. Permanent-key signing is blocked on the separately held unlock secret/existing signing environment.
