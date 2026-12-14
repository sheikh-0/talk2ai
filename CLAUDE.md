# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

**Talk2AI**: a personal Android Auto app for talking to an AI assistant (Claude, ChatGPT or Gemini, the user's choice) by voice while driving. Tap the mic on the car screen, speak, and the answer is read aloud through the car speakers. With "keep the conversation going" on, it listens again after each answer. It is a sibling of Car-a-oki (`../car-a-oki`) and copies its build setup and car-surface approach. `README.md` covers use, setup and known limits.

Application ID and package are `app.talk2ai`. Don't change the application ID after the first Play upload.

## Commands

```sh
./gradlew assembleDebug testDebugUnitTest lintDebug   # the gate: zero warnings, zero lint issues
./gradlew testDebugUnitTest --tests '*TalkEngineTest*'
./gradlew assembleStaging   # R8-shrunk release build as app.talk2ai.staging
```

Voice loop test without speaking: `src/testHook` (`DebugTestReceiver`) is compiled into debug and staging builds, never release, and only adb can reach it (it requires `DUMP`). The recording plays on the first listen only; follow-ups hear silence.

```sh
say -o q.wav --file-format=WAVE --data-format=LEI16@16000 "What's the weather in Haifa tomorrow?"
adb push q.wav /data/local/tmp/ && adb shell "run-as app.talk2ai sh -c 'cat /data/local/tmp/q.wav > files/q.wav'"
#   staging has no run-as: adb push q.wav /sdcard/Android/data/app.talk2ai.staging/files/
adb shell cmd deviceidle whitelist +app.talk2ai   # else Android blocks a background app's network (see below)
adb shell am broadcast -f 32 -n app.talk2ai/app.talk2ai.DebugTestReceiver --es provider CLAUDE --es model claude-haiku-5-5 --es wav q.wav
adb logcat -s SpeechListener Talk2AI AudioFocus
adb shell cmd deviceidle whitelist -app.talk2ai
```

Other extras: `--es action stop|new`, `--ez search false`, and keys without putting them on adb's command line (logcat records those): `--es action key [--es keyfor CHATGPT]` reads and deletes `files/api.key`, and `adb shell 'read k; am broadcast … --es action setkey --es key "$k"' < keyfile` works for staging. A never-opened staging install can't be started by a broadcast: open it once.

Like Car-a-oki, a real car shows the app only if Google Play installed it (internal testing track). Debug builds work on the Desktop Head Unit.

## Build setup

minSdk 33. Dependencies on top of Car-a-oki's: OkHttp and kotlinx-serialization-json (no serialization plugin: requests are built with `buildJsonObject`) for ChatGPT and Gemini, whose SDKs would be far bigger. Extra source folders must be added as `kotlin.directories` (AGP 9 built-in Kotlin ignores `java.srcDir` for `.kt`).

Otherwise the same as Car-a-oki, with the same traps: AGP 9 built-in Kotlin (no `org.jetbrains.kotlin.android`; KGP pinned on the root buildscript classpath), Gradle wrapper 9.9.1 checksum-pinned, stable artifacts only, release shrunk with R8 because of the Anthropic Java SDK. minSdk is 33 because `RecognizerIntent.EXTRA_AUDIO_SOURCE` is API 33.

## Architecture

```
car/TalkScreen ──tap──▶ TalkEngine.start(listener) ◀── ui/MainActivity (phone mic)
                              │
       Listener (voice/SpeechListener: AudioInput ─pipe─▶ SpeechRecognizer, + Endpointer)
       Assistant (assistant/: Limited ▶ UsageRecording ▶ Tracing ▶ Routing ▶ ClaudeAssistant | HttpAssistant(OpenAi/GeminiProtocol))
       Voice (voice/Speaker: TextToSpeech)      Focus (voice/AudioFocus)
                              │
                     StateFlow<TalkState> ──▶ car/SurfaceRenderer + TalkRenderer, ui/MainScreen
```

- **`talk/` is pure.** `TalkEngine` drives listen → think → speak over the `Listener`/`Assistant`/`Voice`/`Focus` ports (`talk/Ports.kt`) and is tested with fakes. Keep `android.*` out of `talk/`, `assistant/` (except `ClaudeUsageStore`) and `Endpointer`/`SpokenText`, because the JVM tests can't run it.
- **Audio input.** In the car, `CarMicInput` reads the car's microphone through `CarAudioRecord` (Car API level 5). On the phone it's `AudioRecord`. Either way, `SpeechListener` writes the audio into a pipe that `SpeechRecognizer` reads through `EXTRA_AUDIO_SOURCE`, and runs `Endpointer` on the same audio to decide when the user stopped talking. Closing the pipe ends the recognizer's session.
- **Recognizer findings (Pixel, Dec 2026), keep them:** the default (online) recognizer refuses with error 9 (insufficient permissions) when the app isn't in the foreground, which is always the case in the car, so the on-device recognizer is the default. With app-supplied audio, a plain session's final result comes back empty even though partials arrive. A **segmented** session (`EXTRA_SEGMENTED_SESSION`) returns the text in `onSegmentResults`. `Callbacks.finish` also falls back to the last partial.
- **Audio focus is best effort.** Android refuses focus to apps that aren't on screen. The conversation runs anyway; only the music isn't paused.
- **Providers.** `Provider` + `AiModel` (three models each, list prices, per-search price) are the single table; `TalkSettings` keeps a key and a model per provider. Claude goes through the Anthropic Java SDK (`ClaudeAssistant`); ChatGPT (Responses API) and Gemini (`generateContent`) through `HttpAssistant` with a pure `Protocol` each, which is where request/response/error logic lives and is tested. `RoutingAssistant` picks the provider per call and runs replies through `PlainText.clean` (search answers carry citations and markdown). Model IDs and prices were taken from the vendors' docs in Dec 2026; re-verify when changing them. ChatGPT and Gemini have not been called live yet (no keys); their tests use documented shapes.
- **Dot** (`Provider.DOT`, `metered = false`) is the user's ChatGPT dot. Dots have no API, and ChatGPT doesn't notify the phone of Dot's replies (tested Dec 2026, so a notification bridge can only send), so `assistant/slack/SlackDotAssistant` DMs the dot in Slack with the user's own token (`chat:write`, `im:history`, `im:read`, `users:read`), polls the chat and the question's thread, and reads each Dot message out through `announce` as it arrives; it returns `Reply.Done(spoken = true)` so `TalkEngine` doesn't say it twice. Only the newest question is sent. Dot has one placeholder `AiModel` with zero prices, no search switch and no monthly limit. Not yet tested against real Slack.
- **Opening other assistant apps from the car** (spike, Dec 2026, not built): Android blocks the background launch unless the app holds `SYSTEM_ALERT_WINDOW` and shows an overlay. With it, ChatGPT's `https://chatgpt.com/voice` opens over the lock screen; Grok's `xai-grok://voice` gets its microphone silenced while the phone is locked; Claude's voice shortcut activity isn't exported, and Gemini couldn't be reached that way.
- **Web search** is on by default; the model decides when to search. Claude uses `WebSearchTool20260318` (max 3 uses) and resumes `pause_turn` up to twice, sending the container id. Measured on Claude (Dec 2026): one search ≈ 27K input tokens and 18 s; the older `WebSearchTool20250305` was slower (44 s). Searches count in `TokenUsage.searches` and the monthly limit.
- **Background network.** Android blocks network for an app in the cached state (`blocked=APP_BACKGROUND`), which is how an adb-triggered test runs; hence the `deviceidle whitelist` step above. In the car, the host binds the app, so it isn't cached.
- **Conversation history** stays in `TalkEngine` until "new conversation". A failed reply removes the unanswered user turn. `AssistantPrompt.window` sends at most the last 30 turns, starting from a user turn.
- **Privacy:** never log what the user said, the answers, or the API key. Logs carry phases, counts, tokens and timing only. The key lives in the `secrets` prefs file, which is excluded from backup.
- **Car side:** NAVIGATION category used only for the drawing surface, as in Car-a-oki. `NavigationTemplate` needs an `ActionStrip`. `SurfaceRenderer` keeps `lockCanvas(null)` on its own thread. Never call `navigationStarted()`.

## Testing conventions

JVM unit tests only (`app/src/test`), coroutine tests with `runTest`. Before trusting a new test, break the code it covers and confirm it fails. Note that `./gradlew -q` hides the `FAILED` lines.
