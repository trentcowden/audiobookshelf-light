# AGENTS.md

## What this repo is

Kol: an unofficial Audiobookshelf client for the Light Phone III. The repo is a **fork of [lightphone/light-sdk](https://github.com/lightphone/light-sdk)** (git remote `upstream`); everything outside `tool/` is the inherited SDK. The tool is the `:tool` Gradle module, package `com.trentcowden.kol`. Work happens in `tool/`. Don't edit `sdk/`, `plugin/` or `gradle/libs.versions.toml`: Light's build server takes only `gradle.properties` (its `sdkVersion` picks the SDK), `tool/build.gradle.kts`, `tool/lighttool.toml` and `tool/src/main/` and builds them against its own stock SDK, so changes elsewhere never ship. Propose SDK fixes upstream instead.

`ref/` (git-ignored, may be missing) holds reference clones (light-sdk, fenleon/audiobooks, audiobookshelf-app, BookPlayer) and research notes in `ref/notes/*.md` (ABS API, the wedge analysis, Light UI conventions).

## Commands

Needs JDK 17 and 21 plus the Android SDK (API 36). Always pass `-DlightSdk.toolOnly=true`; it makes `settings.gradle.kts` configure only the tool and the SDK modules it needs instead of the whole SDK.

```bash
./gradlew :tool:assembleDebug -DlightSdk.toolOnly=true        # build
./gradlew :tool:testDebugUnitTest -DlightSdk.toolOnly=true    # all unit tests
./gradlew :tool:testDebugUnitTest -DlightSdk.toolOnly=true --tests 'com.trentcowden.kol.ProgressPolicyTest'  # one class (add .methodName for one test)
./gradlew :tool:lintDebug -DlightSdk.toolOnly=true            # lint (RestrictedApi is an error)
adb install -r tool/build/outputs/apk/debug/tool-debug.apk    # sideload
adb logcat -s AbsPlayback                                     # player event log
```

CI (`.github/workflows/tool.yml`) runs test + lint + assembleDebug on JDK 17. light-sdk's own release workflows were removed because they fail in a fork.

For the LightOS emulator, switch `serverPackage` in `tool/lighttool.toml` and build with `-DlightSdk.allowAltServerPackage=true`. `lighttool.toml` is also where the tool's id, version, permissions and capabilities (`detached-audio`, `cleartext-http`) live.

Unit tests are plain JVM (`unitTests.isReturnDefaultValues = true`, so `android.*` calls are no-ops). The API client is tested against Ktor's `MockEngine`; `TestSupport.kt` has `FakeCipher` (stands in for the Keystore) and `tempDir()`/`freshAuthStore()`. `AuthStore` and `SettingsStore` have `resetForTest()`.

## Architecture

There's no Application class in a Light tool, so state lives in process-wide `object`s. Every screen calls `AppInit.init(filesDir)` (idempotent) to wire up the stores.

- **`api/`**: `AbsApi`, the Audiobookshelf client: sign-in (password or API key), token refresh, library, downloads, progress, playback sessions.
- **`storage/`**: every persisted file goes through `VersionedJsonFile` (`{"version": n, "data": …}` envelope, `migrate` on upgrade, ignore data from a newer version). Bump the version and add a migration when changing a stored shape. Tokens are encrypted via `TokenCipher` (Android Keystore); the password is never stored.
- **`downloads/`**: download queue and per-book manifests. **Books play only from downloads**; there's no streaming playback.
- **`playback/`**: the core, and the part that's easiest to break:
  - `Playback` (singleton) owns everything audio: UI commands, mapping multi-file books onto one timeline, verifying Play actually started, sleep timer. Everything touching the handle/book/session runs on the main thread under its `lock`.
  - `PlayerSlot` holds the **one** detached `LightAudioPlayer` handle.
  - `ProgressSync` saves position locally every few seconds and syncs it to the server through a playback session. Offline positions are marked unsynced and uploaded later.
  - `ProgressPolicy` holds the pure, tested rules for where a book resumes (local vs server reconcile: newer wins; rewind 15s after a pause over 5 minutes).
- **`library/`**: `Catalog` sorting, search, list rows.
- **`screens/`**: Compose UI on the SDK's `LightScreen`/`LightViewModel`. `AbsScreen.kt` contains `ActivityWatch`, which detects activity teardown (the SDK doesn't report it) so the player handle can be released. `SearchScreen` places the SDK's embedded keyboard (`SearchKeyboard.kt`) itself so results follow each keystroke; `editText` fills the screen and returns the text only at the end. Use `editLine` for any other text entry. After an SDK update, check that search still types.

### The detached-audio wedge (read before touching playback)

The SDK allows one detached audio handle per process. `LightActivity` has no `onDestroy`, so a handle owned by a screen leaks when Android destroys the activity. Every later `newPlayer()` then throws and all taps silently do nothing until the phone reboots (light-sdk #299, #225). The rules:

- The handle lives in `PlayerSlot` inside the `Playback` singleton, never in a screen or ViewModel.
- Release it when `ActivityWatch` sees the activity go away, synchronously, while its binding is still valid.
- Never trust a "Ready" handle. Re-check before use, verify Play started, rebuild and retry once, and show an error instead of failing silently.
- Keep Settings → **Reset Player** working as the escape hatch (it closes the tool if a player still can't be built).
- Always use the same `LightPlayerSpec`.

## Conventions

- Follow `TOOL_GUIDELINES.md` (Light's Tool Library rules): no analytics/ads, talk only to the user's ABS server, follow LightOS design.
- Passive status text (offline, syncing) goes in **Settings**, not the home/library screen. Main screens show only actionable things (real failures, unsynced work). A centered message is fine when there's nothing else to show.
- `README.md` is user-facing (features, known issues, privacy). Update it when behaviour it describes changes.
