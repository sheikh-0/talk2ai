# Talk2AI

Talk to Claude, ChatGPT or Gemini while driving. Open Talk2AI on the Android Auto screen, tap **Talk**, ask a question, and hear the answer through the car speakers. With **Keep the conversation going** on, it listens again for a few seconds after each answer, so you can follow up without touching the screen.

## Calls, messages and navigation in 0.15

Set up **In the car → Calls and messages** on the phone while parked.

- Allow contacts and handoff notifications. For cellular calls, also allow Phone. Ask “Call Alex” or “Call Катя on WhatsApp”. The app matches Android contacts locally, reads back the name and channel, and waits for a separate yes. It cancels uncertain matches. WhatsApp must expose a synced voice-call contact to Android. A WhatsApp request never falls back to cellular.
- In text mode, a bare “Call …” without a matching contact or “Reply …” without a recent message can go to the selected assistant as a normal question. Explicit WhatsApp calls, SMS drafts and requests to read a message stay local when recognized directly. During confirmation, listen for the name and details. The car shows a generic prompt while the phone displays the readback.
- With Talk2AI visible on an unlocked phone, confirmation opens WhatsApp’s voice-call action. If Talk2AI is in the background or the phone is locked, the assistant tells you the call is pending. When parked, unlock the phone and tap the Talk2AI notification within one minute. If alerts are disabled, the assistant explains how to retry. WhatsApp may ask for another tap. For a new SMS, say “Text Alex saying I’m outside”, confirm and review the draft in your SMS app.
- Turn on **Show WhatsApp and SMS messages** and grant notification access. **Read incoming messages aloud** is separate and works while the phone app is visible, Android Auto is connected or Drive mode is active. Only the latest eligible notification is kept, for up to two minutes. The car host can shorten text. Anyone nearby can see or hear the message.
- Say “Read my message” or “Reply I’m on my way”. For translation with an AI provider that supports tools, try “Reply in Hebrew, I’ll arrive in ten minutes”. Confirm the sender, group if present, and text after readback. The original notification must still have a supported **Reply** action. A newer message invalidates a pending reply. No inbox history, attachments or photos are fetched. Android recognition and installed voices limit language support. Live audio and requests for translation go to the selected provider.
- Say “Use Waze to take me to Lisbon Airport” with the unlocked phone app visible to request Waze directly. For explicit Waze requests in the car, the assistant explains before handing off that Android Auto chooses the map app. Open Waze in Android Auto first and check the destination in the app that opens. Ordinary directions skip this reminder. Handoff instructions stay on screen for up to 15 seconds after speech.

## Drive diagnostics

**Diagnostics** at the bottom of the phone screen records recent technical events by default. After a problem, tap **Mark issue** when parked. **Save log** creates a JSON Lines file in the location you choose. **Record events** pauses or resumes recording. **Clear log** removes all local segments. Exported copies are independent.

To inspect the installed Play build on an authorized USB or wireless ADB connection, run the following from the repository. No root access, debug build or running conversation is needed. Use a new filename for each capture.

```sh
python3 tools/diagnostics.py --output "$HOME/Talk2AI-$(date +%Y%m%d-%H%M%S).jsonl"
python3 tools/diagnostics.py /path/to/saved.jsonl --tail 200
```

With multiple devices, add `-s SERIAL` from `adb devices`. Use `--variant debug` or `--variant staging` for separate test installations. The underlying read-only command is `adb exec-out content read --uri content://com.talk2ai.diagnostics/events`.

Events carry UTC time, milliseconds since boot, build number, a random process identifier and a sequence. Group a conversation by process and session. The script displays local computer time. **WAKE_HEARTBEAT** counts silent frames every 1,500 idle reads. **WAKE_RESULT** records a decoder decision. A missed phrase may produce no decision. **NAV_SENT** means the handoff call returned. Only the map app can confirm the actual destination. **PREVIOUS_EXIT** uses the Android process exit reason when available. A new process or an unfinished session can indicate an interruption.

The phone rotates four private 1 MiB files, oldest first. Recent queued events may be lost on abrupt termination. A dropped count flags write failures or queue overflow. The log excludes spoken content, addresses, coordinates, keys and audio. No automatic uploads. Treat exported files as private because they show usage times and settings.

## Gemini 4 Live

Select **Assistant → Gemini**, save a [Google AI Studio API key](https://aistudio.google.com/app/apikey) and leave **Gemini 4 Live** on. A key saved for Gemini in 0.8 still works if its project permits Live sessions. **Test Gemini Live** sends one fixed text request and checks that audio comes back. It uses no microphone, profile or location and plays no sound. For full conversations, tap Talk or say “Yo Gemini” in Drive mode with provider selection enabled.

The Live option streams speech directly to Google and receives audio in the selected voice. Choose Zephyr, Kore, Puck or Charon. **Interrupt by voice** defaults to off in 0.11. An explicit previous choice is preserved. With it off, the app drains the microphone locally while Gemini speaks and resumes sending audio after playback and a short echo delay. Wait for “Listening” before the next question. With it on you can speak over Gemini. Two consecutive interruptions pause microphone transmission during replies for the rest of that session. The Android speech packs are still needed for the separate destination check. Saved facts, recent turns and optional location are included when the session opens.

[Gemini 4 Live](https://aistudio.google.com/docs/models/gemini-4-live) supports eligible free projects. Check the project's [Live limits](https://aistudio.google.com/docs/rate-limits#gemini-4-live) and [pricing](https://aistudio.google.com/docs/pricing#gemini-4-live). Live mode leaves Google Search and Maps grounding off. Navigation uses the app's own map handoff. A failed Live request ends the session. Turn Live off explicitly to use Gemini text models and Android speech. The app estimates costs at paid list prices and applies any monthly limit even for a free key. The app cannot detect your billing tier.

## Drive mode

While parked, choose an assistant, configure its key, grant microphone access and enable **Drive mode** on the phone. For Android Auto directions, open Talk2AI once on the car so the host can supply a car session. Allow notifications for a stop button. The first start unpacks the offline English model and can take several seconds. The phone mic needs to be within earshot.

**Start Drive mode above 10 km/h** is optional and off by default. While the phone app is visible and active, it uses precise GPS speed and waits for at least six seconds of reliable readings above 10 km/h. This can also trigger as a passenger or on a bike. The app stops checking speed when it leaves the foreground or Drive mode starts. Once running, Drive mode continues if you lock the phone. Stop pauses auto-start for 15 minutes. You can start manually at any time. Location sharing with the assistant is controlled separately.

Say **Hey Jarvis**, pause and wait for the tone, then ask your question. At the end of the conversation the app returns to local wake detection. Drive mode stays on for at most eight hours, including while locked. Stop it using the ongoing notification or the phone switch. It uses battery. It does not replace the vehicle's assistant button.

Enable **Choose assistant by voice** to address a provider for one conversation. Say “Yo Claude”, “Yo Dot”, “Yo Gemini”, or “Yo ChatGPT” (also “Yo Chat” or “Yo GPT”). Follow-ups stay with that provider. “Hey Jarvis” and **Talk** use the default saved on the phone or in the car. Switching to a different assistant starts a fresh conversation and keeps your saved profile and memories. Configure each provider first. Dot still depends on Slack notification replies and has no access to the app's memory or car tools.

For mixed-language directions try Gemini 4 Live or ChatGPT voice mode, or choose **I speak** and **Second language** on Android 14+ with both speech packs installed. Android's recognizer may ignore switching. Gemini Live gets both language preferences directly. “Answers in” takes precedence. Selecting the second language as the primary swaps the pair. If Android rejects a bilingual session, Talk2AI can retry with one configured language using the same recording. The initial audio stays in memory for this attempt only. Ask “Отвези меня на רחוב דיזנגוף 50, תל אביב”. Wait for the address readback and tone, then say a clear “да”, “כן” or “yes” in a recognized language. An ambiguous reply or silence cancels. The check uses Android speech recognition and installed reading voices even for live conversations. A missing voice can prevent confirmation. Try again with the full corrected destination. Exact addresses saved by voice as home, work, school or place.* can skip readback. The map app resolves the final address.

Say “Remember that my work address is …”, “Change my work address to …” or “Forget my work address”. Check **About you** for up to 32 saved facts and a per-item Forget button. New conversation clears recent turns and leaves these facts in place. The original profile note is edited manually. Saved facts and your note are shared with each selected non-Dot assistant. They do not sync across phones.

The wake model is [Vosk small US English 0.15](https://alphacephei.com/vosk/models) under Apache 2.0. Its archive, SHA-256 and notices live in app/src/main/assets/wake. No connection is needed for keyword detection. Provider mark outlines come from [Simple Icons](https://github.com/simple-icons/simple-icons/tree/13.21.0/icons).

### Navigation and the car screen

Open Waze or Google Maps on Android Auto, then open Talk2AI. Tap **Talk** and ask for directions. For a new place, check the address and wait for the tone before saying “yes”. The listening indicator appears once the recorder opens. Give a short yes or no. The phone recognizes the prompt language first. If it misses a short word, it can reuse the same recording with the alternate speech pack, usually English. This leaves the conversation language unchanged. Tap **No** or **Yes** on either screen if needed. The buttons apply only to the current request. Silence ends recording after about 3.2 seconds. Microphone startup, recognition and retries share a 5.5 second deadline. A tentative yes cannot start navigation, a call or a reply.

The car host chooses the navigation provider. Talk2AI registers for [place lookup](https://developer.android.com/training/cars/apps/poi) and sends the destination through [CarContext](https://developer.android.com/reference/androidx/car/app/CarContext#startCarApp(android.content.Intent)). The map app resolves the address and may ask you to select a result or start guidance. If Android Auto still shows an old navigation provider after an upgrade, reconnect and open your preferred map first.

Talk2AI opens in a compact pane. **Talk** starts listening and **Stop** ends the active turn. **Switch AI** saves a configured assistant as the default on both screens, even with wake words off. Assistants marked **Set up on phone** need credentials first. The new-chat icon clears the conversation.

On hosts with Car App API 7 or later, tap **Show chat** in the header to see the animated logo and conversation text. Press **Back** to return to the compact pane. Changing views leaves the current conversation and microphone state alone. Both views show the installed version and offer **Switch AI**. Android Auto controls how much space the panel takes.

On the phone, keep Talk2AI visible and unlocked for navigation. The app requests driving directions using Android's preferred compatible app. Android may show a chooser when no default is set.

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
4. **App content**. Keep the published [privacy policy](https://github.com/sheikh-0/talk2ai/blob/main/PRIVACY.md) current. Check the URL against the version being tested. Google exempts apps active exclusively on [internal testing from the Data safety form](https://support.google.com/googleplay/android-developer/answer/10787469?hl=en). Check [permission declarations](https://support.google.com/googleplay/android-developer/answer/9214102?hl=en) when uploading the bundle and complete any forms the Console requests.

Before wider distribution, review all data flows against [PRIVACY.md](PRIVACY.md), including Live audio, assistant prompts, optional location, contacts, phone calls and notification access. Notification access supports Dot, music controls, and opt-in WhatsApp and SMS previews and replies. The app uses the system SMS composer and notification replies. It requests neither SMS database nor call log permissions.

The car service declares POI and hands directions to a separate navigation app. Check category fit, message previews and animation against the [car app quality guidelines](https://developer.android.com/docs/quality-guidelines/car-app-quality) before wider distribution. Review risks include general assistant features outside POI and animated graphics while driving. The compact pane uses a static logo.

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
- Wake phrases alone do not open a car session. If the car host closes the session, reopen Talk2AI on Android Auto for directions.

## Development

Run `./gradlew testDebugUnitTest assembleDebug lintDebug`. In a disposable debug install, `adb shell am broadcast -f 32 -n com.talk2ai.debug/app.talk2ai.DebugTestReceiver --es action liveReplay` runs three simulated Gemini turns through the device audio player with silent replies and synthetic mic frames. Result 1 means all three finished, playback echo was suppressed, and the recorder closed. No key, microphone permission or network is needed. The debug-only action `recognize` accepts `--es wav q.wav --es primary en-US --es contains weather,London` and optionally `--es second ru-RU`. It changes only debug language preferences and checks the words locally against recognition output. Result 1 means matched, 2 unmatched, 3 recognition failure and 4 silence. In a debug build, use `--es action approvalReplay --es wav yes.wav --es primary ru-RU --es second en-US` for synthetic approval tests. This uses the on-device recognizer with a silent 100 ms cue mask and never triggers an action. Result 1 means yes, 2 means no, 3 other speech, 4 silence, 5 recognition failure and 6 timeout. The debug and staging test receiver accepts `--es action paneTest` to check 100 compact and 40 animated templates plus the assistant picker on-device. A successful run returns 140. In a disposable debug install, use `memoryWrite`, stop the process, then `memoryRead` to check persistence and delete the test fact. For offline keyword testing, place a mono 16 kHz PCM16 WAV at `files/wake.wav` in the debug package and use `wakeTest`. Use `preview` to render 210 sample frames under `files/preview`. See `CLAUDE.md` for the other test commands.

To test the handoff while parked, use a disposable debug install on the Desktop Head Unit and grant it microphone access. Open the map app, then Talk2AI. Place a recording named `yes.wav` in the debug app’s private files (mono PCM16 at 16 kHz, with 350 ms of leading silence). Run `adb shell am broadcast -f 32 -n com.talk2ai.debug/app.talk2ai.DebugTestReceiver --es action routeTest --es wav yes.wav --ez headUnitMic true --es primary ru-RU --es prompt ru-RU`. The simulated Gemini server requests Oceanário de Lisboa, Portugal. The test reopens the car recorder for the confirmation and replaces its audio with the file. **This can start real navigation.** Verify the destination in the map app and stop the route. Repeat with a negative recording and verify that no request is made. The broadcast result alone does not establish that a map opened.

Privacy policy: [PRIVACY.md](PRIVACY.md).
