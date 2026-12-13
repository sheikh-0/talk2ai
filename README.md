# Talk2AI

Talk to Claude while driving. Open Talk2AI on the Android Auto screen, tap the mic, ask anything, and hear the answer through the car speakers. With **Keep the conversation going** on, it listens again for a few seconds after each answer, so you can follow up without touching the screen.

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

## Known limits

- Needs Android 13+ and a car that supports Car App API level 5 (car microphone).
- Music doesn't pause while you talk. Android only gives audio focus to apps on screen, and in the car the app is never "on screen" in that sense.
- You can't interrupt an answer by talking; tap stop. (Hearing you over the car speakers needs echo cancellation.)
- ChatGPT and Gemini haven't been tried with real keys yet.
- Uses the NAVIGATION category only to draw its screen, so it takes the map slot while open.

## Development

See `CLAUDE.md`.
