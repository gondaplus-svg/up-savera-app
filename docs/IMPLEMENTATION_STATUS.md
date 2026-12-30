# Build 199 implementation status

## Implemented in source
- Separate dual-model branch: build-199-dual-model.
- Gemma 4 E2B IT retained with its Build-198 filename, path, expected size and SHA-256.
- SmolVLM2-500M added with its published file size and SHA-256.
- Independent model files, resumable WorkManager jobs and per-model unique work names.
- SHA-256 verification before atomic final rename.
- Model selection, one active engine at a time, and model-specific deletion.
- Existing Room chat database retained.
- LiteRT-LM updated to 0.19.0, required by the current SmolVLM2 bundle.
- CPU backend selected as the conservative compatibility baseline; GPU is not enabled until device testing.

## Model integrity metadata
- Gemma 4 E2B IT: 2,588,147,712 bytes; SHA-256 181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c.
- SmolVLM2-500M: 363,085,824 bytes; SHA-256 7b432bbc0a5c54ba15ecb2f039a7711c1cfb1fe38badec01397a076b5043f74e.

## Validation still required
1. Successful GitHub Actions Gradle build.
2. Install and update behaviour on the user's Android device.
3. Model downloads, resume, checksum failure and low-storage handling.
4. Text and image inference for both models in airplane mode.
5. Model switching, deletion isolation and chat-history preservation.
6. RAM pressure, app backgrounding and repeated model initialization on the target device.

No physical-device validation is claimed by this source change.
