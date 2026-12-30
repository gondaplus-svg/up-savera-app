# RouteMind Offline Android — Build 199

Build 199 is a separate dual-model development build based on the native offline Android source branch. It does not overwrite Build 198.

## Included models
- Gemma 4 E2B IT — retained at the original app-private model path so a compatible existing installation can reuse its verified model file.
- SmolVLM2-500M — added as an independent model download (approximately 363 MB).

Each model has its own download job, file path, size and SHA-256 verification. The app runs one model at a time; switching models closes the previous engine. Deleting one model does not delete the other model or chat history.

## Build
- Android Studio / JDK 17
- Android SDK 36
- Gradle 8.13
- LiteRT-LM Android 0.19.0

GitHub Actions builds the debug APK on pushes to this branch and retains the artifact for 14 days.

## Important validation
This is a test build, not a production-certified release. Test installation, both model downloads, SHA-256 verification, offline text inference, image inference, switching, deletion, download resume, low-storage handling and memory use on the target phone before treating it as stable.
