# Talk2AI privacy policy

Effective 14 December 2026.

Talk2AI is a voice assistant for Android Auto. You talk to it in the car and it reads out an answer
from the AI assistant you chose: Claude (Anthropic), ChatGPT (OpenAI), Gemini (Google), or your
ChatGPT dot, reached through Slack. This
policy explains what the app does with your data. The short version: the app has no server of its
own, collects no analytics, and keeps no record of your conversations.

## What the app handles

**Your voice.** While a conversation is running, the app records from the car's microphone (or the
phone's) and passes the audio to Android's speech recognizer to turn it into text. When the phone
supports on-device recognition, that happens on the phone. If it doesn't, Android's default speech
recognition service is used, which may send the audio to its provider (usually Google) under that
provider's privacy policy. The app itself does not save or upload any audio.

**What you say, as text, and the answers.** The recognized text of your question goes, together with
the earlier turns of the same conversation, to the AI provider you picked in the app. The answer
comes back as text and is read out by the phone's text-to-speech engine. The conversation is kept
only in memory, so it can be continued, and is gone when you start a new one or the app stops. It is
never written to storage.

**Dot through Slack.** If you choose Dot, the recognized text of your question is posted as a direct
message to your dot in your Slack workspace, as you, using a Slack user token you create. The app
reads that direct-message conversation to find Dot's answers and reads them out. It only reads the
conversation with your dot (and the names of the people you have direct messages with, to find it),
and stores nothing from Slack.

**Web search.** When "Search the web" is on, the provider you picked may search the web to answer.
The search is run by that provider, not by the app.

**Your API key.** You enter your own API key for each provider (for Dot, a Slack user token). Each key is stored only on the phone,
in the app's private storage, and is excluded from Android backup and device transfer. It is sent
only to the provider it belongs to, to authenticate requests.

**Settings and spending totals.** Your choices (assistant, model, language, monthly limit, and so on)
and running totals of tokens, searches and estimated cost are stored on the phone. They may be
included in your Android backup. They contain no conversation content.

## Who receives data

- **The AI provider you choose**, which receives your questions, the conversation so far, and your
  API key. What it does with them is governed by your agreement with it:
  [Anthropic](https://www.anthropic.com/legal/privacy),
  [OpenAI](https://openai.com/policies/privacy-policy/),
  [Google](https://policies.google.com/privacy).
- **Slack**, if you choose Dot: your questions become messages in your Slack workspace, which your
  dot (OpenAI) reads and answers there, under [Slack's privacy policy](https://slack.com/trust/privacy/privacy-policy)
  and your agreement with OpenAI.
- **Android's speech recognition service**, as described above, when on-device recognition isn't
  available.

Nobody else. The app has no server, no analytics, no advertising and no crash reporting of its own,
and it does not sell or share data.

## Permissions

- **Microphone**: to hear your questions, only while a conversation is running.
- **Internet**: to reach the AI provider you chose.
- **Android Auto templates and surface**: to draw the app on the car's screen.

## Deleting your data

Remove a key in the app, or uninstall the app, which deletes everything it stored on the phone. Data
held by an AI provider is managed through your account with that provider.

## Children

The app is not directed at children under 13.

## Changes and contact

Changes to this policy are published at this address, with a new effective date; the history of the
file shows every change. Questions: open an issue at
[github.com/sheikh-0/talk2ai/issues](https://github.com/sheikh-0/talk2ai/issues).
