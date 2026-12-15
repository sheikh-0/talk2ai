# Talk2AI

Talk to Claude, ChatGPT or Gemini while driving. Open Talk2AI on the Android Auto screen, tap the mic, ask anything, and hear the answer through the car speakers. With **Keep the conversation going** on, it listens again for a few seconds after each answer, so you can follow up without touching the screen.

## Gemini 4 Live

Select **Assistant → Gemini**, save a [Google AI Studio API key](https://aistudio.google.com/app/apikey) and leave **Gemini 4 Live** on. A key saved for Gemini in 0.8 still works if its project permits Live sessions. **Test Gemini Live** sends one fixed text request and checks that audio comes back. It uses no microphone, profile or location and plays no sound. For full conversations, tap Talk or say “Yo Gemini” in Drive mode with provider selection enabled.

The Live option streams speech directly to Google and receives audio in the selected voice. Choose Zephyr, Kore, Puck or Charon. **Interrupt by voice** keeps streaming during replies so you can speak over the assistant. Turn it off if car speakers cause false interruptions. The Android speech packs are still needed for the separate destination check. Saved facts, recent turns and optional location are included when the session opens.

[Gemini 4 Live](https://aistudio.google.com/docs/models/gemini-4-live) supports eligible free projects. Check the project's [Live limits](https://aistudio.google.com/docs/rate-limits#gemini-4-live) and [pricing](https://aistudio.google.com/docs/pricing#gemini-4-live). Live mode leaves Google Search and Maps grounding off. Navigation uses the app's own map handoff. A failed Live request ends the session. Turn Live off explicitly to use Gemini text models and Android speech. The app estimates costs at paid list prices and applies any monthly limit even for a free key. The app cannot detect your billing tier.

## Drive mode

While parked, choose an assistant, configure its key, grant microphone access and enable **Drive mode** on the phone. For Android Auto directions, open Talk2AI once on the car so the host can supply a car session. Allow notifications for a stop button. The first start unpacks the offline English model and can take several seconds. The phone mic needs to be within earshot.

**Start Drive mode above 10 km/h** is optional and off by default. While the phone app is visible and active, it uses precise GPS speed and waits for at least six seconds of reliable readings above 10 km/h. This can also trigger as a passenger or on a bike. The app stops checking speed when it leaves the foreground or Drive mode starts. Once running, Drive mode continues if you lock the phone. Stop pauses auto-start for 15 minutes. You can start manually at any time. Location sharing with the assistant is controlled separately.

Say **Hey Jarvis**, pause and wait for the tone, then ask your question. At the end of the conversation the app returns to local wake detection. Drive mode stays on for at most eight hours, including while locked. Stop it using the ongoing notification or the phone switch. It uses battery. It does not replace the vehicle's assistant button.

Enable **Choose assistant by voice** to address a provider for one conversation. Say “Yo Claude”, “Yo Dot”, “Yo Gemini”, or “Yo ChatGPT” (also “Yo Chat” or “Yo GPT”). Follow-ups stay with that provider. “Hey Jarvis” and taps use the phone default. Provider changes clear the transcript. Configure each provider first. Dot still depends on Slack notification replies and has no access to the app's memory or car tools.

For mixed-language directions try Gemini 4 Live or ChatGPT voice mode, or choose **I speak** and **Second language** on Android 14+ with both speech packs installed. Android's recognizer may ignore switching. Ask “Отвези меня на רחוב דיזנגוף 50, תל אביב”. Wait for the address check, then say a clear “да”, “כן” or “yes” in a recognized language. An ambiguous reply or silence cancels. The check uses Android speech recognition and installed reading voices even for live conversations. A missing voice can prevent confirmation. Try again with the full corrected destination. Exact addresses saved by voice as home, work, school or place.* can skip readback. The map app resolves the final address.

Say “Remember that my work address is …”, “Change my work address to …” or “Forget my work address”. Check **About you** for up to 32 saved facts and a per-item Forget button. New conversation clears recent turns and leaves these facts in place. The original profile note is edited manually. Saved facts and your note are shared with each selected non-Dot assistant. They do not sync across phones.

The wake model is [Vosk small US English 0.15](https://alphacephei.com/vosk/models) under Apache 2.0. Its archive, SHA-256 and notices live in app/src/main/assets/wake. No connection is needed for keyword detection. Provider mark outlines come from [Simple Icons](https://github.com/simple-icons/simple-icons/tree/13.21.0/icons).

Tap the split-pane icon on the car screen for a standard Android Auto pane with a static provider logo, status and Talk/Stop button. No conversation text is sent to the pane. Back restores the animated transcript while the conversation continues. The host controls the pane layout and image size. Both screens belong to the same NAVIGATION app.

To check Waze alongside the pane, start a route in Waze while parked. Open Talk2AI, tap the divided rectangle, then return to the [Android Auto dashboard](https://support.google.com/androidauto/answer/6348063?hl=en) and check whether both the Waze map and Talk button are visible. Ask a short question in the pane and return to Waze to verify that the original route remains active. If the dashboard only shows one app, try “Hey Jarvis” with Waze full-screen and Drive mode on. Talk2AI never claims active route guidance.

## How it works

- Taps use the car or phone mic. Wake phrases use the phone mic. Text mode prefers Android on-device speech recognition.
- What you said goes to the assistant you picked in the phone app, with your own API key for it: **Claude** (Anthropic), **ChatGPT** (OpenAI) or **Gemini** (Google AI Studio). Each offers three text models, from strongest to cheapest. An optional monthly spending limit covers all of them together.
- **Dot** (your ChatGPT dot, **experimental**) works differently: there's no API for dots, so Talk2AI messages your dot in Slack, as you, and reads its messages out as they arrive. Dot keeps its own memory and runs on your ChatGPT plan; nothing is billed through Talk2AI. Setup below.
- **Web search** (on by default outside Gemini Live) lets the assistant look up weather, traffic, news and other live information. It searches only when a question needs it. A searching answer takes longer, often 10 to 20 seconds, and costs more, mostly for reading the results: about 3¢ on the cheapest models, up to about 12¢ on the strongest.
- In text mode, the answer is read by the phone's **text-to-speech** in the language you picked (English, Hebrew, Russian, Ukrainian, French, Spanish, German, Portuguese).
- The conversation stays in memory until a provider change, **New conversation** or process exit.
- **ChatGPT voice mode** (on by default with ChatGPT): speech to speech through OpenAI's Realtime API. It hears you directly and answers in its own voice; the microphone is muted while it speaks (tap the circle to stop it). Looking things up goes through ChatGPT's text model with web search. Roughly 5 to 10 cents a minute (mini: about a third).
- **About you**: a note the assistant reads before every conversation (home and work addresses, languages, music), so "take me home" works.
- Say **"over"** at the end to get an answer at once instead of waiting for a pause (switch in Voice).
- **Actions**: "take me to …" starts the car's navigation app (Waze or Google Maps) on the car screen; "play …" plays in YouTube Music; "switch to Russian" changes the language, and "answer in English" keeps you speaking one language while answers come in another (also on the phone: **I speak** and **Answers in**). The assistant gets the car's current address, so it can resolve nearby places, and Portuguese addresses said in Russian or English.

See PRIVACY.md for recognition, provider and memory settings.

## Setup

1. For the phone, install the staging APK. For a real car, use [a trusted Android Auto installation source](https://developer.android.com/training/cars/testing), such as Google Play internal testing.
2. Open Talk2AI on the phone, allow the microphone, pick the assistant and paste its key (Anthropic: console.anthropic.com, OpenAI: platform.openai.com, Google: aistudio.google.com; Dot: see below).
3. Optional: pick the model, a monthly limit, the language, and the voice (Android's text-to-speech settings).

Before a trip, use **Voice** to prepare the speech packs on Wi-Fi. Check **Conversation** for download progress or a retry. Android may queue the request without reporting a percentage. “Wake off” on the car means the phone is not listening for keywords. Enable Drive mode on the phone while parked and check **Choose assistant by voice** for the “Yo” phrases.

### Dot via Slack (experimental)

Dot ignores messages posted through Slack's API (Slack marks them as sent by an app), so Talk2AI sends your question as a reply to the latest Slack notification from your dot, which Slack sends as you. That works only while such a notification is on the phone, and in testing (Dec 2026) Slack often didn't push Dot's replies to the phone. Treat it as a preview until OpenAI opens a proper route to dots.

1. Use a Slack workspace of your own (a free one is fine), not a work one: the token can read your direct messages there.
2. Connect your dot to that workspace from the dot's settings in ChatGPT, then open a direct message with it in Slack and say hello. Sign in to the workspace in the Slack app on the phone, with notifications on.
3. At api.slack.com/apps: **Create an App** → **Paste a manifest**, pick that workspace, and use user scopes `im:history`, `im:read`, `users:read` (no bot scopes). **Create and Install**, then allow.
4. Copy the **User OAuth Token** (starts with `xoxp-`, not the `xapp-` app-level token) into Talk2AI → Assistant → Dot.
5. In the same section, tap **Allow notification access** and turn Talk2AI on.

Talk2AI finds the direct message with a bot whose name contains "dot". It sends only your newest question (Dot remembers the rest). Dot often answers in steps ("One sec, checking…", then the answer); each message is read out as it arrives, and Talk2AI waits a little longer after a short one. An answer that comes after it stopped waiting is read at the start of your next question.

## Install for a real car: Play internal testing

Use **Internal testing** for a private installation on a real car. Android Auto’s unknown sources switch does not apply to Car App Library apps. The separate staging APK is for phone testing.

Signing uses Car-a-oki's upload key (Play allows one upload key for several apps): `keystore.properties` in the project root, git-ignored, points at `~/.android/car-a-oki-upload.jks`.

One-time setup in the Play Console:
1. **Create app**: name Talk2AI, app, free.
2. **Test and release → Setup → Advanced settings → Form factors**: add **Android Auto** and accept its terms.
3. **Testing → Internal testing → Testers**: pick the same email list as Car-a-oki.
4. **App content**: the microphone permission means Play wants a **privacy policy** URL: use https://github.com/sheikh-0/talk2ai/blob/main/PRIVACY.md. The **Data safety** form should match it: Live modes stream microphone audio directly to Google or OpenAI. Text modes use Android speech recognition and send the recognized text to the provider. The app keeps no audio or conversation log. API keys authenticate requests. There are no analytics. Notification access (Dot only) is used to reply to Slack notifications from the user's dot; their text is never read or kept.

Each release:
1. Raise `versionCode` in `app/build.gradle.kts`, then `./gradlew bundleRelease`.
2. Check the R8 build on the phone first: `./gradlew assembleStaging`, install `app-staging.apk`, open it once, and run a question (see CLAUDE.md).
3. **Internal testing → Create new release**: upload `app/build/outputs/bundle/release/app-release.aab` (first time: accept Play App Signing), optionally `app/build/outputs/mapping/release/mapping.txt`, then **Save and publish**.
4. First time only: on the phone, open the Testers tab's "Join on the web" link, accept, and install from the Play Store. The Play copy has separate preferences from the debug and staging apps. Enter your key in that copy.
5. Reconnect the phone to the car; if Talk2AI isn't in the launcher, tick it under Android Auto settings → **Customize launcher**.

The Play Store icon (512 × 512) is `play/icon-512.png`.

## Known limits

- Needs Android 13+ and a car that supports Car App API level 5 (car microphone).
- Car and wake turns require audio focus. If focus is unavailable, enable drive mode from the phone while parked and try again.
- Voice interruption is available in Gemini 4 Live. Tap Stop in any mode to end the conversation.
- Both screens use the same NAVIGATION app category. Switching to the pane does not guarantee that another app’s map will stay visible.

## Development

Run `./gradlew testDebugUnitTest assembleDebug lintDebug`. The debug and staging test receiver accepts `--es action paneTest` to build 60 pane configurations on-device. In a disposable debug install, use `memoryWrite`, stop the process, then `memoryRead` to check persistence and delete the test fact. For offline keyword testing, place a mono 16 kHz PCM16 WAV at `files/wake.wav` in the debug package and use `wakeTest`. Use `preview` to render 210 sample frames under `files/preview`. See `CLAUDE.md` for the other test commands.

Privacy policy: [PRIVACY.md](PRIVACY.md).
