# Implementation status

## Architecture
- Native Android app: Kotlin + Jetpack Compose.
- On-device inference: LiteRT-LM Android runtime.
- Model: Gemma 4 E2B IT in the .litertlm package.
- Download to app-private internal storage, SHA-256 verification, then local inference.
- Text and image inputs use the local LiteRT-LM Conversation API.
- No Cloudflare Worker, remote AI endpoint, server fallback, analytics SDK, or crash-upload service is configured.

## Model integrity
- Upstream: https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm
- File: gemma-4-E2B-it.litertlm
- SHA-256: 181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c
- Approximate download size: 2.59 GB.
- Licence: Apache-2.0.

## Current implementation boundary
This is a source-code bootstrap, not a tested release APK. It has not been compiled in Android Studio or run on a physical device in this environment.

## Required before release
1. Gradle sync/build with JDK 17 and Android SDK 36.
2. Verify LiteRT-LM 0.16.1 resolves and compile-check the Kotlin API against the resolved artifact.
3. Test text and image inference on physical 8 GB RAM devices. Test 6 GB separately; do not claim support until proven.
4. Test model download interruption, process death, low disk space, corrupted download, reinstall, and airplane-mode inference.
5. Implement resumable downloads, chat history persistence, robust engine lifecycle handling, and model licence acknowledgement.
6. Add automated tests and a signed release build.

## Network behaviour
The INTERNET permission is retained for the first model download. The inference class contains no network client or server endpoint. Once the verified model is installed, ordinary inference is local and should work in airplane mode. Reinstalling or clearing app data removes the model and requires another download.
