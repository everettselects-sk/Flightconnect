# iOS validation — iPhone SE

Version 1.8, iOS build 1, deployment target iOS 17+. Tested source: `e5fd10d3ddb793084efc1e0e041cb498c939b4ca` on `feature/travelconnect-ios-se`.

GitHub Actions run 48012339068 completed successfully December 8, 2026 UTC using Xcode 26.6:

- iPhone SE (3rd generation) simulator build and tests: passed.
- Four policy unit tests: passed (airline mapping, SSID byte length, primary box state/label, portal URL validation).
- Two UI tests: passed (connection box changes to airline sign-in and opens it; airplane box gives supported Control Center instructions).
- Generic physical-iPhone SDK Release compilation with signing disabled: passed.
- Test results retained as the `iphone-se-test-results` workflow artifact.

Local plist, scheme XML, asset JSON and Mac install-script syntax checks passed. Android companion 1.8 build 24 also passed its 89 tests, lint and release build, and was signed with the established Android key.

## Still requires the Mac / handset

The CI jobs use unsigned builds. They do not create a phone-installable signed IPA. The connected physical SE must be signed/provisioned and installed using the user's existing Xcode Apple account via `bash ios/scripts/install-on-se.sh`. Hotspot Configuration and Access WiFi Information capabilities must be permitted for that account and included in the new app's provisioning profile.

The UI tests use a DEBUG-only simulated network; they do not validate actual Wi-Fi joining, Apple permission prompts, hotel web authentication, private-address continuity, or external browser cookies on a physical phone. Live iOS 26 device tests remain pending. No TestFlight publication has been performed.

Xcode emitted Swift 6 migration warnings for the location-delegate conformance (the project deliberately uses Swift 5 mode), a deprecated onChange signature, and standard test-framework stripping/AppIntents messages. Neither the simulator/test run nor the physical SDK compilation had build errors.
