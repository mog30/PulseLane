# PulseLane

Open-source native Android rhythm game written in Kotlin, inspired by *Project SEKAI: Colorful Stage!*.
PulseLane ports the gameplay logic of [`sonolus-next-sekai`](https://github.com/Sonolus) to native
Kotlin / OpenGL ES 3.0 / Jetpack Compose (Material 3 Expressive+).

## Features

- **Sonolus-compatible resources:** imports unpacked `.scp` packs (levels, skins, effects, particles, backgrounds)
  and standalone `.usc` (v1/v2) / `.sus` charts. No manual conversion required.
- **Zero-GC gameplay engine:** exact Next SEKAI timing (`TimeScale`/`Scroll`), perspective stage with camera
  and dynamic stage transforms, 60-FPS judgment windows, multi-touch input solver, score/combo/life.
- **Auto difficulty:** osu!-style strain model rates every chart; authors may override the rating manually.
- **OpenGL ES 3.0 renderer:** batched quad renderer, slide connectors, particles, backgrounds.
- **Low-latency audio:** `AudioTrack` BGM with hardware `AudioTimestamp` PLL clock, `SoundPool` SFX, offset calibration.
- **Material 3 Expressive+ UI:** library, gameplay HUD, results, settings, AGSL shaders on Android 13+ (graceful fallback on 8–12).

## Requirements

- Android 8.0+ (API 26), OpenGL ES 3.0, landscape.
- JDK 17 and Android SDK (`compileSdk 36`) to build.

## Build

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk
./gradlew testDebugUnitTest assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

`local.properties` must point to your Android SDK (`sdk.dir=/path/to/Android/Sdk`).

## Importing content

Open the app, press **Import**, and pick a `.scp`, `.usc`, or `.sus` file (or open one from a file manager).
Standalone `.usc` / `.sus` charts have no audio and play silently.

## Project layout

| Path | Purpose |
| --- | --- |
| `core/model` | Sonolus DTOs and editable `Chart` IR |
| `data` | Room DB, pack storage, `.scp` / `.usc` / `.sus` parsers, importer |
| `engine` | Pure-Kotlin gameplay engine (timing, layout, judgment, difficulty, world) |
| `renderer` | OpenGL ES 3.0 renderer and AGSL shaders |
| `audio` | BGM, SFX, clock, calibration |
| `ui` | Jetpack Compose screens |

## License

See [LICENSE](LICENSE). PulseLane ships no music tracks.
