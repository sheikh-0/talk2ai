# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

**Talk2AI**: a personal Android Auto app for talking to an AI assistant (Claude, ChatGPT or Gemini, the user's choice) by voice while driving. Tap Talk on the car screen, speak, and the answer is read aloud through the car speakers. With "keep the conversation going" on, it listens again after each answer. It is a sibling of Car-a-oki (`../car-a-oki`) and copies its build setup and car-surface approach. `README.md` covers use, setup and known limits.

The application ID is `com.talk2ai` (Play fixed it when the app was created); the Kotlin package stays `app.talk2ai`. Never change the application ID: Play won't accept another. Debug builds are `com.talk2ai.debug`, so they install next to the Play copy.

## Commands

```sh
./gradlew assembleDebug testDebugUnitTest lintDebug   # the gate: zero warnings, zero lint issues
./gradlew testDebugUnitTest --tests '*TalkEngineTest*'
./gradlew assembleStaging   # R8-shrunk release build as com.talk2ai.staging
```

Voice loop test without speaking: `src/testHook` (`DebugTestReceiver`) is compiled into debug and staging builds, never release, and only adb can reach it (it requires `DUMP`). The recording plays on the first listen only; follow-ups hear silence.

```sh
say -o q.wav --file-format=WAVE --data-format=LEI16@16000 "What's the weather in Haifa tomorrow?"
adb push q.wav /data/local/tmp/ && adb shell "run-as com.talk2ai.debug sh -c 'cat /data/local/tmp/q.wav > files/q.wav'"
#   staging has no run-as: adb push q.wav /sdcard/Android/data/com.talk2ai.staging/files/
adb shell cmd deviceidle whitelist +com.talk2ai.debug   # else Android blocks a background app's network (see below)
adb shell am broadcast -f 32 -n com.talk2ai.debug/app.talk2ai.DebugTestReceiver --es provider CLAUDE --es model claude-haiku-5-5 --es wav q.wav
adb logcat -s SpeechListener Talk2AI AudioFocus
adb shell cmd deviceidle whitelist -com.talk2ai.debug
# music, as the assistant would start it (needs notification access: cmd notification allow_listener com.talk2ai.debug/app.talk2ai.assistant.slack.SlackReplyListener)
adb shell "am broadcast -f 32 -n com.talk2ai.debug/app.talk2ai.DebugTestReceiver --es action music --es q 'queen we will rock you'"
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
- **Dot** (`Provider.DOT`, `metered = false`) is the user's ChatGPT dot. Dots have no API, and ChatGPT doesn't notify the phone of Dot's replies (tested Dec 2026, so a notification bridge can only send), so `assistant/slack/SlackDotAssistant` talks to it in Slack. **Experimental**: Dot ignores messages posted through the API, even with a user token (Slack marks them as sent by an app; tested Dec 2026 with a plain DM, an @-mention and a thread reply), but answers a reply sent from a Slack notification. So the question goes out through `SlackReplyListener` (a notification listener that keeps the reply action of the newest Slack notifications whose title matches the dot, `DotNotification`), and answers are read with the user's token (`im:history`, `im:read`, `users:read`). Slack didn't push Dot's replies to the phone in testing, so there's often nothing to reply to. It polls the chat and every thread with new replies (Dot answers in a thread), and reads each Dot message out through `announce` as it arrives; it returns `Reply.Done(spoken = true)` so `TalkEngine` doesn't say it twice. Only the newest question is sent. Dot has one placeholder `AiModel` with zero prices, no search switch and no monthly limit. Reading was tested against real Slack; sending through a notification has not succeeded end to end yet.
- **Opening other assistant apps from the car** (spike, Dec 2026, not built): Android blocks the background launch unless the app holds `SYSTEM_ALERT_WINDOW` and shows an overlay. With it, ChatGPT's `https://chatgpt.com/voice` opens over the lock screen; Grok's `xai-grok://voice` gets its microphone silenced while the phone is locked; Claude's voice shortcut activity isn't exported, and Gemini couldn't be reached that way.
- **Actions** (`assistant/AssistantTools`, `actions/`): the model gets three tools, `navigate(destination)`, `play_music(query)`, `set_language(language)` and `set_answer_language(language|same)`, defined once and rendered per provider (Claude SDK `Tool`, OpenAI `function` tools, Gemini `functionDeclarations`). A call is final: it becomes `Reply.Done.actions`, nothing is sent back to the model. `TalkEngine` applies a language switch before speaking the reply (so the confirmation is in the new voice) and runs navigation and music after it, then ends the turn instead of listening over them. `PhoneActionRunner` does the work: `Navigator` uses `CarContext.startCarApp(ACTION_NAVIGATE, geo:0,0?q=…)` while a car session is open (`AppGraph.car`), else a `google.navigation:` directions intent from the visible phone app. For new places, `TalkEngine.navigate` waits for Live to release the microphone, reads back the destination and checks a fresh `Listener.confirm` turn. Only a clear affirmative reply authorizes the handoff. Gemini may reject search combined with function tools on some models; `HttpAssistant` then retries once without search.
- **YouTube Music** (tested on the phone, Dec 2026): its media session takes `playFromUri` from other apps, but refuses `playFromSearch` ("Cannot play track"), its media browser service refuses other apps, and a media-button broadcast doesn't wake it. So `YouTubeMusicSearch` finds the song through YouTube Music's own web search (`youtubei/v1/search`, songs filter, no key; unofficial, can change) and `MusicPlayer` plays `watch?v=ID&list=RDAMVM ID` (a radio, so music goes on) through the session, found with `MediaSessionManager.getActiveSessions` (needs notification access; the listener component is `SlackReplyListener`). Only active sessions are listed: YouTube Music must be playing or paused; otherwise the link is opened as an activity, which Android blocks from the background.
- **Location** (`place/`): `PhoneLocation` gives the last fix if under a minute old (else a fresh one, 3 s at most) reverse-geocoded by Android's `Geocoder`; it goes into the system prompt as an address with coordinates. The prompt tells the model that destinations are often Portuguese while the user speaks Russian or English, and to pass `navigate` the local spelling.
- **ChatGPT voice mode** (`live/`): `AppGraph.talk(input)` picks it when ChatGPT and `liveVoice` are on and a key and budget exist, else the normal listener. `TalkEngine.startLive(LiveConversation)` keeps state, history, focus and actions; `RealtimeConversation` drives the OpenAI Realtime WebSocket (GA interface, checked 2026-12: `session.update` with `type: realtime`, PCM 24 kHz only, `semantic_vad`, input transcription, function tools; events in `RealtimeProtocol`, pure and tested). The mic (16 kHz) goes through `Resampler` to 24 kHz in 100 ms appends and is muted while the model speaks (no echo cancellation on the car path; barge-in would interrupt itself). Tool calls are answered after `response.done` with `function_call_output` + `response.create`; navigation and music end the session after the confirmation. Realtime has no web search, so `look_up(question)` runs ChatGPT's text model with search. Prices per token kind are in `LivePrices`; `TokenUsage.pricedUsd` carries the exact cost. Test: `--es provider CHATGPT --ez live true --es wav q.wav` on `DebugTestReceiver`.
- **Status circle**: `ProviderMark` draws each assistant's mark in code (look-alikes in brand colours, not logo files: the repo is public). `OrbMotion` (pure, tested) says how it moves per phase; `SurfaceRenderer` runs a ~25 fps frame loop only while not idle, and `TalkRenderer` reuses its text layouts between frames. `--es action render` on `DebugTestReceiver` writes every assistant × phase to `files/frames/*.png` to look at without a car.
- **About you / end word**: `TalkSettings.profile` (kept in the `secrets` prefs, out of backups, max 4000 chars) goes into the system prompt in `<about_user>`; `EndWord` (pure, tested) finishes listening 0.4 s after the text so far ends in "over" / "приём" / "câmbio"…, and the word stays in the text (the prompt says to ignore it), so "the game is over" keeps its meaning.
- **Answer language**: `TalkSettings.answerLanguage` (null = the language spoken) goes into the prompt, and `voiceLanguage` picks the text-to-speech voice; `set_language` resets it.
- **Car microphone** needs `androidx.car.app:app-projected`: `CarAudioRecord.create` loads `ProjectedCarAudioRecord` by name and throws without it (the 0.1 and 0.2 Play builds failed with "The microphone didn't start"). The big status circle is a tap target through `SurfaceCallback.onClick` (host API 5).
- **Web search** is on by default; the model decides when to search. Claude uses `WebSearchTool20260318` (max 3 uses) and resumes `pause_turn` up to twice, sending the container id. Measured on Claude (Dec 2026): one search ≈ 27K input tokens and 18 s; the older `WebSearchTool20250305` was slower (44 s). Searches count in `TokenUsage.searches` and the monthly limit.
- **Background network.** Android blocks network for an app in the cached state (`blocked=APP_BACKGROUND`), which is how an adb-triggered test runs; hence the `deviceidle whitelist` step above. In the car, the host binds the app, so it isn't cached.
- **Conversation history** stays in `TalkEngine` until "new conversation". A failed reply removes the unanswered user turn. `AssistantPrompt.window` sends at most the last 30 turns, starting from a user turn.
- **Privacy:** never log what the user said, the answers, or the API key. Logs carry phases, counts, tokens and timing only. The key lives in the `secrets` prefs file, which is excluded from backup.
- **Car side:** The POI category lets Android Auto route directions to the active map app. The old NAVIGATION category sent our own requests back to Talk2AI. `TalkScreen` starts with a `PaneTemplate` and offers the animated transcript via `MapWithContentTemplate` on API 7+. `SurfaceRenderer` keeps `lockCanvas(null)` on its own thread. Never call `navigationStarted()`.

## Testing conventions

JVM unit tests only (`app/src/test`), coroutine tests with `runTest`. Before trusting a new test, break the code it covers and confirm it fails. Note that `./gradlew -q` hides the `FAILED` lines.
