# Talk2AI privacy policy

Effective 15 December 2026.

Talk2AI is a voice assistant for Android Auto. You talk to it in the car and it reads out an answer
from the AI assistant you chose: Claude (Anthropic), ChatGPT (OpenAI), Gemini (Google), or your
ChatGPT dot, reached through Slack. This
policy explains what the app does with your data. The short version: the app has no server of its
own, collects no analytics, and keeps no record of your conversations.

## What the app handles

**Drive mode and wake phrases.** When you enable drive mode, the phone microphone listens for wake phrases using an offline Vosk model. This continues while locked until you stop the mode, Android stops the service or eight hours elapse. Wake audio is processed in memory and is neither saved nor sent to a provider. The wake detector pauses during a conversation. A detected phrase starts a conversation through the default provider or, if enabled, the assistant named in the wake phrase. As with other speech recognition, false triggers are possible. Stop the mode from the phone or notification.

**Optional automatic Drive mode.** When you enable GPS auto-start, Talk2AI checks speed using precise location while the phone app is visible and active. Sustained speeds over 10 km/h can start the microphone service, including when you are a passenger. GPS monitoring for this feature ends when the app leaves the foreground or Drive mode starts. The speed detector stores no position history and sends no location to a provider. Sharing location for answers is a separate setting. Turning off automatic start does not stop a running Drive mode. Use its Stop control.

**Your voice in text mode.** While a conversation is running, the app records from the car's microphone (or the
phone's) and passes the audio to Android's speech recognizer to turn it into text. When the phone
supports on-device recognition, that happens on the phone. If it doesn't, Android's default speech
recognition service is used, which may send the audio to its provider (usually Google) under that
provider's privacy policy. The app itself does not save any audio.

**Gemini 4 Live.** When Gemini is selected, Live mode is on by default, including after an upgrade. It sends microphone audio to Google during the conversation, along with your prompt context, recent turns, saved profile and optional location. Google sends back audio, transcriptions and requested actions. With “Interrupt by voice” enabled the microphone keeps streaming while Gemini speaks. Turn it off to pause transmission during playback. Turn off Gemini 4 Live to use Android speech recognition instead. The “Test Gemini Live” button sends a fixed test sentence without your personal context or microphone audio. Google handles data according to its [Gemini API terms](https://ai.google.dev/gemini-api/terms), which vary by region and billing status.

**ChatGPT voice mode.** If you choose ChatGPT with "Voice mode" on, the app streams the microphone
audio itself (not just text) to OpenAI's Realtime API while a conversation is running, and OpenAI
answers with spoken audio, which the app plays and does not keep. OpenAI also returns a text
transcript of both sides, shown on the screen. The microphone is paused while the answer is spoken.
This audio is handled under OpenAI's API terms, like the text you send to ChatGPT. To look things up
on the web, the voice model can pass a question to ChatGPT's text model, which searches as described
under "Web search".

**What you say, as text, and the answers.** The recognized text of your question goes, together with
the earlier turns of the same conversation, to the AI provider you picked in the app. The answer
comes back as text and is read out by the phone's text-to-speech engine. The conversation is kept
only in memory, so it can be continued, and is gone when you start a new one or the app stops. It is
never written to storage.

**Dot through Slack (experimental).** If you choose Dot, the recognized text of your question is
sent to your dot in your Slack workspace, as you, as a reply to the latest Slack notification from
your dot on the phone. For that, the app asks for notification access. It looks only at the Slack
app's notifications, keeps in memory the sender name and reply button of the newest ones, and never
reads, keeps or logs their text; other apps' notifications are ignored. To find Dot's answers, the
app reads your direct-message conversation with your dot using a Slack user token you create, and
reads them out. It only reads that conversation (and the names of the people you have direct
messages with, to find it), and stores nothing from Slack.

**Your location.** With "Share location with the assistant" on and permission granted, the app may send a recent position with a text request or at live session setup, including the street address Android's geocoder gives for it, and the coordinates. This lets the
assistant find nearby places and addresses. The app doesn't store or log the location. Turn the
switch off, or deny the permission, and no location is sent.

**About you.** If you write something in "About you" (for example your home address or the music you
like), it is stored only on the phone, outside backups, and sent to the AI provider you chose with
each question, so the assistant can use it. Clear the text to stop sending it.

**Saved facts.** Explicit requests to remember facts can add or replace entries in local app preferences excluded from backups. They are included with the profile when talking to a selected AI provider other than Dot. Provider changes clear recent conversation text. Facts remain across provider changes and restarts. Remove individual facts in About you or by asking the assistant to forget them. The separate profile note must be edited manually. Removing local information does not retract data already sent to a provider.

**Actions.** When you ask for navigation, the destination is handed to your navigation app (Waze or
Google Maps). When you ask for music, the app sends the search words, and nothing else, to YouTube
Music's search to find the song, then asks the YouTube Music app on the phone to play it. Controlling
YouTube Music uses the notification access you grant; the app doesn't read other apps' notifications
for this.

**Web search.** When "Search the web" is on, the provider you picked may search the web to answer.
The provider runs the search. Gemini 4 Live does not use Google Search or Maps grounding.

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
- **YouTube Music (Google)**, if you ask for music: the search words, under
  [Google's privacy policy](https://policies.google.com/privacy).
- **Android's speech recognition service**, as described above, when on-device recognition isn't
  available.

Nobody else. The app has no server, no analytics, no advertising and no crash reporting of its own,
and it does not sell or share data.

## Permissions

- The **microphone** hears questions, address confirmations and wake phrases when drive mode is enabled.
- **Notifications and a microphone foreground service** provide the drive-mode indicator and stop action. A wake lock keeps detection running while the screen is off.
- **Internet**: to reach the AI provider you chose.
- **Location** (optional): to tell the assistant where the car is, only when you ask something.
- **Notification access** (optional): to start music in YouTube Music, and for Dot.
- **Android Auto templates and surface**: to draw the app on the car's screen.

## Deleting your data

Remove keys, saved facts and profile text separately in the app, or uninstall to remove all local data. Data
held by an AI provider is managed through your account with that provider.

## Children

The app is not directed at children under 13.

## Changes and contact

Changes to this policy are published at this address, with a new effective date; the history of the
file shows every change. Questions: open an issue at
[github.com/sheikh-0/talk2ai/issues](https://github.com/sheikh-0/talk2ai/issues).
