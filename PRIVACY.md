# Talk2AI privacy policy

Effective 17 December 2026.

Talk2AI is a voice assistant for Android Auto. You talk to it in the car and it reads out an answer
from the AI assistant you chose: Claude (Anthropic), ChatGPT (OpenAI), Gemini (Google), or your
ChatGPT dot, reached through Slack. This
policy explains what the app does with your data. The short version: the app has no server of its
own, collects no analytics, and keeps no audio or transcript of your conversations.

## What the app handles

**Local diagnostics.** Starting with 0.12, technical event recording is on by default. The phone retains up to 4 MiB of recent events in private storage excluded from backup. These include timestamps, random process and session identifiers, build and Android version numbers, relevant settings and permission states, wake phrase decisions, microphone state, language and provider choices, text lengths, token counts, action types, handoff results and technical errors. Android may supply a previous process exit reason. Logs contain no recordings, conversation text, saved fact values, addresses, coordinates, notification content or API keys. Older entries rotate out. The app sends no diagnostics automatically. Computers you authorize for Android debugging can read a snapshot. In **Diagnostics** you can pause recording, mark an issue, clear the local log or save a copy to a location you select. Copies remain there until you delete them.

**Drive mode and wake phrases.** When you enable drive mode, the phone microphone listens for wake phrases using an offline Vosk model. This continues while locked until you stop the mode, Android stops the service or eight hours elapse. Wake audio is processed in memory and is neither saved nor sent to a provider. The wake detector pauses during a conversation. A detected phrase starts a conversation through the default provider or, if enabled, the assistant named in the wake phrase. As with other speech recognition, false triggers are possible. Stop the mode from the phone or notification.

**Optional automatic Drive mode.** When you enable GPS auto-start, Talk2AI checks speed using precise location while the phone app is visible and active. Sustained speeds over 10 km/h can start the microphone service, including when you are a passenger. GPS monitoring for this feature ends when the app leaves the foreground or Drive mode starts. The speed detector stores no position history and sends no location to a provider. Sharing location for answers is a separate setting. Turning off automatic start does not stop a running Drive mode. Use its Stop control.

**Your voice in text mode.** While a conversation is running, the app records from the car's microphone (or the
phone's) and passes the audio to Android's speech recognizer to turn it into text. When the phone
supports on-device recognition, that happens on the phone. If it doesn't, Android's default speech
recognition service is used, which may send the audio to its provider (usually Google) under that
provider's privacy policy. The app itself does not save any audio.

**Gemini 4 Live.** When Gemini is selected, Live mode is on by default, including after an upgrade. It sends microphone audio to Google during the conversation, along with your prompt context, recent turns, saved profile and optional location. Google sends back audio, transcriptions and requested actions. “Interrupt by voice” is off by default. When enabled the microphone keeps streaming while Gemini speaks, unless repeated interruptions trigger echo protection for the rest of that session. With it off the app discards microphone audio locally during playback. Turn off Gemini 4 Live to use Android speech recognition instead. The “Test Gemini Live” button sends a fixed test sentence without your personal context or microphone audio. Google handles data according to its [Gemini API terms](https://ai.google.dev/gemini-api/terms), which vary by region and billing status.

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
your dot on the phone. For that, the app asks for notification access. For Slack, it keeps the sender name and reply button of recent notifications in memory and ignores the notification body. The separate message feature below is optional. To find Dot's answers, the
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

**Contacts and calls.** With Contacts permission, the app matches spoken names against Android phone contacts or WhatsApp voice-call entries on this device. It does not upload the directory. Requests spoken in Live mode or processed by an AI assistant can include the names and outgoing text you say. Translations use that assistant. In text mode, a spoken “Call …” without a local contact match (including when Contacts permission is off) or “Reply …” without a recent message may be an ordinary question. The selected assistant receives that utterance, including any name or text you spoke. The car hides the local confirmation readback, but spoken questions and partial transcripts can still appear in the chat view. The app reads back the proposed action and asks for a separate yes or no before calling, preparing an SMS draft or replying. Calls go to the phone service or WhatsApp. New SMS drafts go to the default messaging app for review. A background handoff can show a one-minute phone notification that opens WhatsApp or a draft.

**Incoming messages.** Message previews and automatic speech are separate switches, both off by default. With previews and Android notification access enabled, Talk2AI looks for new message notifications from WhatsApp and your default SMS app. It keeps the latest sender or group, notification text including emoji, and supported reply action in memory for up to two minutes or until dismissed, replaced or used. It ignores attachment files. Text can appear on the phone and Android Auto display. If you ask for a readout or enable automatic speech, Android's text-to-speech service reads the text. People nearby can see or hear it. Talk2AI does not include incoming message content in AI prompts, saved facts or diagnostics. Your confirmed reply goes through the notification's reply action to the original conversation, including all participants in a group. Disable previews in **In the car** to clear the current message.

**Actions.** Android Auto passes a requested destination to its navigation provider. On the phone,
Talk2AI checks which installed apps can handle directions and asks Android to open the route.
For new destinations, the app reads the address aloud and uses Android speech recognition for a
separate confirmation, including after a Live conversation. This reply does not go back to the
Live assistant. Exact matches to saved places can skip confirmation. When you ask for music, the app sends the search words, and nothing else, to YouTube
Music's search to find the song, then asks the YouTube Music app on the phone to play it. Controlling
YouTube Music uses notification access to control playback.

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

- **Your selected navigation app**, including Waze, receives requested destinations.
- **Your phone service, messaging app or WhatsApp** handles calls, SMS drafts or notification replies you approve.
- **Android’s text-to-speech service** processes text read aloud according to your selected engine and voice.

The app has no server, analytics, advertising or crash reporting of its own. It does not sell data.

## Permissions

- The **microphone** hears questions, address confirmations and wake phrases when drive mode is enabled.
- **Notifications and a microphone foreground service** provide the drive-mode indicator and stop action. A wake lock keeps detection running while the screen is off.
- **Internet**: to reach the AI provider you chose.
- **Location** (optional): to tell the assistant where the car is, only when you ask something.
- Optional **Contacts** permission enables local matching. Optional **Phone** permission enables cellular calls.
- Optional **Notification access** enables music control, Dot replies and, if separately enabled, WhatsApp and SMS previews and replies.
- **Notifications** can also show the temporary button to complete a handoff on the phone.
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
