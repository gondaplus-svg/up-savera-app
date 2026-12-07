# Kodular AIA + Native LiteRT-LM integration

## User delivery target
One importable `.aia` project. Its `assets/external_comps` directory must contain the packaged `.aix` extension; screens, designer metadata, and blocks must already be present. After importing the AIA, the user should not need to import an extension or manually wire blocks. The user will still need to build/export the APK from Kodular and install it.

## Preserve existing implementation
Base: `native-offline-android` at `c1d8e34a1bad396b1acbcfb3290c6f3c0b57fb2d`.
Keep the existing native implementation as the reference for model URL, expected SHA-256, expected file size, resumable download, Room chat history, and LiteRT-LM calls. Do not remove or rewrite the original branch.

## AIA structure
- `youngandroidproject/project.properties`
- `src/appinventor/ai_<owner>/<project>/Screen1.scm`
- `src/appinventor/ai_<owner>/<project>/Screen1.bky`
- `assets/external_comps/<extension-folder>/<extension>.aix`
- UI assets under `assets/`

## AIX proof-of-concept requirements
1. Build a Kodular extension using the supported extension toolchain.
2. Expose lifecycle-safe asynchronous blocks/events for model status, download progress, text inference, image inference, errors, and cleanup.
3. Package all required runtime dependencies and native libraries. Verify the extension does not rely on unavailable classes in Kodular's runtime.
4. Check whether LiteRT-LM's Kotlin API can be consumed safely from the extension's Java/Kotlin build toolchain and whether its transitive AAR/JNI dependencies can be bundled without class conflicts.
5. Test both Companion and final APK; the final APK is authoritative.

## App behaviour
- First launch: explain model size and storage requirement, then download the verified model with progress, retry/resume, checksum validation, and clear failure messages.
- Subsequent launch: detect the verified model and initialize the local engine.
- Chat: local-only text inference, local history, cancel/clear history controls.
- Vision: image picker, safe image copy/downscale, local-only image inference.
- Offline contract: no cloud inference endpoint, no server fallback, no Cloudflare Worker.

## Release gates
- AIA parses and imports in Kodular Creator.
- Embedded AIX is discovered automatically after AIA import.
- Kodular build completes.
- Model download verifies exact size and SHA-256.
- Text inference succeeds in airplane mode.
- Image inference succeeds in airplane mode.
- Download resume, process death, low-storage, checksum failure, and engine lifecycle are tested.
- Do not label the deliverable complete until these gates pass.
