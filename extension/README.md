# OSIA Offline AI — Kodular Extension

This is the first native-extension implementation track for the single-file Kodular AIA deliverable.

## Fixed runtime

- Model: Gemma 4 E2B IT in LiteRT-LM format
- Runtime: Google LiteRT-LM Android Kotlin API
- Inference: on-device only; no cloud AI endpoint or server fallback
- Extension builder: Rush 2 (Kotlin + Maven/AAR dependency support)

## Current block surface

| Block | Purpose |
|---|---|
| DownloadModel(url, path, bytes, sha256) | Resumable HTTPS download, exact size check, SHA-256 verification |\n| SetModelPath(path) | Point to a local model file |
| Initialize() | Initialize GPU engine; retry with CPU if GPU initialization fails |
| GenerateText(prompt) | Stream local text generation |
| AnalyzeImage(path, prompt) | Send local image plus prompt to multimodal inference |
| Sha256(path) | Calculate SHA-256 of a local file |
| CloseEngine() | Release engine resources |

Events: DownloadProgress, DownloadFinished, StatusChanged, TokenGenerated, GotResponse, ErrorOccurred.

## Important implementation status

This is a source-level first pass, not a released or verified AIX. The GitHub Actions workflow is intended to compile it. Compilation may expose Rush metadata, Kotlin API, dependency shading, or native-library keep-rule changes that must be corrected before packaging.

The downloader and the AIA designer/blocks are separate remaining work:
1. Harden and test resumable model download against HTTP 200/206, interrupted transfer, wrong length, and wrong digest.
2. Confirm the model URL and pinned model revision against the model card.
3. Add persistent local chat history and cancellation.
4. Build the AIA Screen1 designer metadata and connected blocks.
5. Import the AIA into Kodular and test the final APK in airplane mode for both text and image input.

Do not label the deliverable complete until the AIX build, AIA import, APK build, model verification, and offline inference gates all pass.

## Build

Rush 2 requires JDK 17+. From this directory:

```sh
rush deps sync
rush build
```

The output AIX is written under `out/`.
