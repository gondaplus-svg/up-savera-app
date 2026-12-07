# Implementation status

## Implemented in this branch
- Native Android project structure using Kotlin, Jetpack Compose and Gradle.
- LiteRT-LM Android runtime integration for local text and image conversations.
- Gemma 4 E2B IT model download from the official LiteRT Community Hugging Face repository.
- App-private internal model storage, free-space check, foreground WorkManager download, HTTP Range resume, SHA-256 validation, and atomic final rename.
- Local Room database for chat history.
- Photo Picker input and local image-file handoff to LiteRT-LM.
- No Cloudflare Worker, remote inference endpoint, server fallback, analytics SDK, or crash-upload service is configured.
- GitHub Actions Gradle build workflow is included.

## Model integrity
- Upstream: https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm
- File: gemma-4-E2B-it.litertlm
- SHA-256: 181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c
- Approximate download size: 2.59 GB.
- Licence: Apache-2.0.

## Validation status
This is an initial source implementation, not a release-certified APK. No successful Gradle build or physical-device test has been observed yet. The CI workflow is committed, but no workflow run result is available in this session.

## Required before release
1. Confirm the Gradle build and exact LiteRT-LM 0.16.1 Kotlin API signatures.
2. Test text and image inference on physical 8 GB RAM devices. Test 6 GB separately; do not claim support until proven.
3. Test download interruption/resume, process death, low disk space, bad checksum, and airplane-mode inference after installation.
4. Improve engine lifecycle handling for activity recreation/backgrounding and prevent duplicate model initialization.
5. Add image downscaling/EXIF handling and clear chat-history controls.
6. Add automated unit/instrumentation tests and a signed release build.

## Network behaviour
The INTERNET permission is retained for initial model acquisition. The inference class contains no network client or server endpoint. Once the verified model is installed, normal inference is intended to run locally and should work in airplane mode. Reinstalling or clearing app data removes the model and requires another download.
