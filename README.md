<p align="center"><img src="docs/banner.png" alt="Pocket Editor" width="100%"></p>

A full video editor for Android, written from scratch in Kotlin with its own OpenGL engine. No account, no ads, no watermark, and nothing you edit leaves the phone.

**[Download the latest version](https://github.com/clintdoesdev/PocketEditor/releases/latest)** for Android 10 or newer (64-bit ARM). After that, the app updates itself.

<p>
<img src="docs/home.jpg" width="24%" alt="Home screen with recent projects">
<img src="docs/timeline.jpg" width="24%" alt="Timeline with overlays, captions and music">
<img src="docs/effects.jpg" width="24%" alt="Effects shown on your own footage">
<img src="docs/export.jpg" width="24%" alt="Export in progress">
</p>

## What it does

**Editing.** Magnetic main track with free layers above and sounds below. Trim, split, reorder, duplicate, replace, freeze, reverse. Speed from 0.1x to 10x, or drawn as a curve. Keyframes for position, size, rotation and opacity. Everything snaps to cuts and beats, and every change can be undone.

**Picture.** 58 effects, 166 transitions and 31 filters, each previewed on your own footage. Exposure to grain sliders, tone curves, eight colour bands and `.cube` LUTs. Crop and straighten, six masks, nine blend modes, green screen, borders and shadows.

**Text.** 24 ready looks, 36 fonts plus your own, outlines, glows, gradients and boxes, and animation by letter, word or line. Arrows, circles, countdowns and progress bars that draw themselves.

**Captions.** Written on the phone from what is said, with the spoken word highlighted. English comes with punctuation, and a second model covers over 1,600 languages, with Yoruba, Igbo and Hausa among them. Edit any word, or bring in and save `.srt` files.

**Sound.** Waveforms, fades, noise removal, 11 voice effects, music that dips under speech, beat detection, cutting to the beat, removing silences, voice recording, text to speech and 30 built-in sound effects.

**Finishing.** H.264 or HEVC up to 4K and 60 frames a second. Exports carry on in the background with a progress notification, and the finished video can be shared straight from the next one.

## How it works

```mermaid
flowchart LR
  P[Project<br/>one immutable document] --> S[Scene<br/>what is visible at time t]
  F[Video files] --> D[MediaCodec<br/>one thread per clip] --> R
  S --> R[Renderer<br/>OpenGL ES 3]
  R --> V[Screen]
  R --> E[Video encoder]
  P --> M[Mixer<br/>48 kHz float]
  M --> A[Speaker]
  M --> E2[AAC encoder]
  E --> O[MP4]
  E2 --> O
```

- **The preview is the export.** Both ask the same `Scene` for the same moment and draw it with the same renderer, only at a different size, so what you see is what you get.
- **The project is one immutable value.** An edit is a function from one project to the next. Undo is a list of earlier projects, and the graphics thread can read a snapshot without locks.
- **Sound is the clock.** Audio is decoded once to disk and mixed in plain Kotlin. The picture follows the position the speaker reports, so the two cannot drift.
- **One colour lookup.** Every slider, curve, colour band, filter and LUT is baked into a single 33x33x33 table, so grading costs the GPU one texture read however much is going on.
- **Frames are never copied.** Decoded pictures wait inside the decoder until the renderer asks for them, then go straight to the GPU.
- **The smart tools run offline.** Captions, noise removal and background removal are open models running on ONNX Runtime. Speech features, the decoder and beat tracking are written in Kotlin and tested on the desktop.

| Module | What is in it |
| --- | --- |
| `core` | The document, every edit, timing, keyframes, animation, audio mixing and stretching, colour, captions, beat and silence detection. Plain Kotlin with no Android in it, covered by unit tests. |
| `app/engine` | OpenGL renderer, shaders, decoders, encoder, type setting, sound cache. |
| `app/ui` | The interface in Jetpack Compose, with its own design system and a hand-drawn timeline. |
| `app/work` | Foreground service, background jobs and notifications. |
| `app/update` | The updater. |

### Updates

Every release carries an `update.json` with the version, size, checksum and notes. The app reads it twice a day and when it opens, downloads the new version on Wi-Fi, and offers to install it. If that file is missing, the app works the same details out from GitHub's description of the release. Before anything is handed to Android it checks the SHA-256 against the release, and that the file is signed with the same key as the app already on the phone.

## Build it

You need JDK 17 and the Android SDK.

```bash
./gradlew :core:test            # the engine's logic, on your computer
./gradlew :app:assembleRelease  # the app, for 64-bit ARM phones
```

Without a signing key the build uses your debug key, which is fine for trying it out. To sign releases, keep the key and its passwords outside the repository and add this line to `local.properties`:

```properties
signing=/path/to/keystore.properties
```

That file holds `storeFile`, `storePassword`, `keyAlias` and `keyPassword`. The key itself can sit next to it, named by `storeFile`.

To publish a version, raise the number in `app/build.gradle.kts`, describe it in `CHANGELOG.md`, commit, and run `tools/release.sh`. It tests, builds, checks the signature and publishes. Making a release on GitHub by hand and attaching the APK works too, as long as the tag is the version, like `v1.2.0`. Phones pick it up from there.

## Credits

- Transitions are adapted from [GL Transitions](https://gl-transitions.com) (MIT). Each author is named next to their work in [`transitions.json`](app/src/main/assets/shaders/transitions.json).
- English captions use [Parakeet](https://huggingface.co/nvidia/parakeet-tdt_ctc-110m) by NVIDIA (CC BY 4.0). Other languages use [Omnilingual ASR](https://github.com/facebookresearch/omnilingual-asr) by Meta (Apache 2.0).
- Noise removal uses [DPDFNet](https://huggingface.co/Ceva-IP/DPDFNet) by Ceva (Apache 2.0). Background removal uses the MediaPipe selfie segmenter by Google (Apache 2.0).
- Icons are Material Symbols by Google (Apache 2.0). The interface is set in Mona Sans by GitHub (OFL). The other fonts are from Google Fonts under the OFL or Apache licence.
- The models run on [ONNX Runtime](https://onnxruntime.ai) by Microsoft (MIT).

Effects, filters, sound effects, text looks and the design are original. Full notices are in [`THIRD_PARTY.md`](THIRD_PARTY.md).

## Licence

Pocket Editor is under the [MIT licence](LICENSE). The fonts, icons, transitions and models named above keep their own licences.
