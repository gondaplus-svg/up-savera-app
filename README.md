# OSIA Offline Android

Native Android app project using Kotlin, Jetpack Compose and LiteRT-LM. It downloads Gemma 4 E2B IT once, verifies its SHA-256 digest, stores it in app-private internal storage, and runs text and image prompts locally.

## Build
- Android Studio with JDK 17
- Android SDK 36
- Open this repository as a Gradle project and build the app module.

## Offline contract
- Internet is used for the initial model download only.
- Inference uses LiteRT-LM on the phone.
- No Cloudflare Worker, remote AI endpoint, server fallback, or online chat route is included.
- Clearing app data or reinstalling removes the model and requires downloading it again.

See docs/IMPLEMENTATION_STATUS.md for remaining validation and release tasks. This source bootstrap is not yet device-certified.

Pull-request builds are configured through GitHub Actions.
