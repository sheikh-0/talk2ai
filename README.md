# Talk2AI

Talk to Claude, ChatGPT or Gemini while driving. Open Talk2AI on the Android Auto screen, tap the mic, ask anything, and hear the answer through the car speakers. With **Keep the conversation going** on, it listens again for a few seconds after each answer, so you can follow up without touching the screen.

## How it works

- The car's microphone (or the phone's, from the phone app) feeds Google's **on-device** speech recognizer.
- What you said goes to the assistant you picked in the phone app, with your own API key for it: **Claude** (Anthropic), **ChatGPT** (OpenAI) or **Gemini** (Google AI Studio). Each offers three models, from strongest to cheapest. An optional monthly spending limit covers all of them together.
- **Web search** (on by default) lets the assistant look up weather, traffic, news and other live information. It searches only when a question needs it. A searching answer takes longer, often 10 to 20 seconds, and costs more, mostly for reading the results: about 3¢ on the cheapest models, up to about 12¢ on the strongest.
- The answer is read by the phone's **text-to-speech** in the language you picked (English, Hebrew, Russian, Ukrainian, French, Spanish, German).
- The conversation is remembered until you tap **New conversation**.

Nothing is stored on a server except what Anthropic receives for each answer. Speech recognition and the reading voice run on the phone.

## Setup

1. Install from the Play internal testing track (a real car only lists Play-installed Car App Library apps).
2. Open Talk2AI on the phone, allow the microphone, and paste an Anthropic API key from console.anthropic.com.
3. Optional: pick the model, a monthly limit, the language, and the voice (Android's text-to-speech settings).

If recognition says the language is downloading, give it a minute on Wi-Fi.

## Install for a real car: Play internal testing

As with Car-a-oki, a real car only lists the app when Google Play installed it, so it goes through the Play Console's **Internal testing** track: listed testers only, no store listing, no Play review.

Signing uses Car-a-oki's upload key (Play allows one upload key for several apps): `keystore.properties` in the project root, git-ignored, points at `~/.android/car-a-oki-upload.jks`.

One-time setup in the Play Console:
1. **Create app**: name Talk2AI, app, free.
2. **Test and release → Setup → Advanced settings → Form factors**: add **Android Auto** and accept its terms.
3. **Testing → Internal testing → Testers**: pick the same email list as Car-a-oki.
4. **App content**: the microphone permission means Play wants a **privacy policy** URL: use https://github.com/sheikh-0/talk2ai/blob/main/PRIVACY.md. The **Data safety** form should match it: audio is turned into text by Android's recognizer (on the phone when supported) and not kept; the recognized text is sent to the chosen AI provider to answer, encrypted in transit, and not stored by the app; API keys stay on the phone; no analytics.

Each release:
1. Raise `versionCode` in `app/build.gradle.kts`, then `./gradlew bundleRelease`.
2. Check the R8 build on the phone first: `./gradlew assembleStaging`, install `app-staging.apk`, open it once, and run a question (see CLAUDE.md).
3. **Internal testing → Create new release**: upload `app/build/outputs/bundle/release/app-release.aab` (first time: accept Play App Signing), optionally `app/build/outputs/mapping/release/mapping.txt`, then **Save and publish**.
4. First time only: on the phone, open the Testers tab's "Join on the web" link, accept, and install from the Play Store. Remove adb copies first (`adb uninstall app.talk2ai`); the API key has to be entered again in the Play copy.
5. Reconnect the phone to the car; if Talk2AI isn't in the launcher, tick it under Android Auto settings → **Customize launcher**.

The Play Store icon (512 × 512) is `play/icon-512.png`.

## Known limits

- Needs Android 13+ and a car that supports Car App API level 5 (car microphone).
- Music doesn't pause while you talk. Android only gives audio focus to apps on screen, and in the car the app is never "on screen" in that sense.
- You can't interrupt an answer by talking; tap stop. (Hearing you over the car speakers needs echo cancellation.)
- ChatGPT and Gemini haven't been tried with real keys yet.
- Uses the NAVIGATION category only to draw its screen, so it takes the map slot while open.

## Development

See `CLAUDE.md`.

Privacy policy: [PRIVACY.md](PRIVACY.md).
