# t5k8wq. The app speaks a text for a conversation and writes the audio into its sandbox — Decision Record

> Date: 2026-12-13
> Affects: `../spec/claude_agent_harness.md`(I19) · `../cp_share/deployment.md` · `server/src/modules/filebox/SpeechSynthesisService.ts` · `server/src/config/tts.properties.ts` · `server/src/controllers/filebox-files.controller.ts` · q-play #2121, #2110 · control-plane #925

## 0. Summary / TL;DR

A conversation making a practice video for the data seminar (#2110) needs its script as speech. The qap key that could
do that, `QPLAY_QAP_GEMINI_KEY`, is the app server's alone, and the sandbox cannot reach qap. The app now answers a third
tool on the `filebox-files` server, `speech_synthesize`: given a text it calls Gemini's speech model through qap from the
app server, wraps the PCM it gets as a WAV and writes it into the conversation's working directory. The key is never
handed to the conversation; the model reads a path and a length.

## 1. Context

- **The key** (control-plane #925, decided 2026-12-12): speech uses the dictation's own key, `QPLAY_QAP_GEMINI_KEY`; no
  second key is issued. Its model list is `*`, so `gemini-2.5-flash-preview-tts` is allowed. Checked 2026-12-11 on a
  Vertex-connected key: Korean synthesis works with the voice `Kore`, and the request needs `"role":"user"`.
- **The dictation is the only thing of the app that talked to qap** (ADR dg50ar, `SttProperties`): the key was never meant to
  reach a sandbox or the Claude harness. That still holds here.
- **The shape was set twice** (zb6vj6, mssfft): a tool the app answers itself, on the filebox turn token, moving bytes
  between the sandbox and elsewhere without the model carrying them.

## 2. Decision

1. **A third tool on `filebox-files`**, `speech_synthesize` — `text`, and optionally `voice`, `style`, `dir`, `name`. The
   same server and token: a turn holds it exactly when it holds the filebox pick (the conversation that makes a video
   already holds filebox for its slides). No new setup pick, so no new screen.
2. **The key stays on the app server.** The app calls `<QPLAY_QAP_URL>/v1beta/models/<QPLAY_TTS_MODEL>:generateContent`
   with the key in the `x-goog-api-key` header, `"role":"user"`, `responseModalities: ["AUDIO"]` and the voice. It is on
   under the dictation's own condition (a qap virtual key `qap_…`); otherwise the tool answers that this server cannot
   speak.
3. **One new variable, the model**, `QPLAY_TTS_MODEL`, default `gemini-2.5-flash-preview-tts`. It is a preview model, so
   its successor is one change.
4. **The answer is a WAV file**: the PCM (24 kHz, 16-bit, mono, or the rate the answer names) in a 44-byte header, written
   the way an access-tool file result is — under `outputs/` unless `dir` says otherwise, under `speech.wav` unless
   `name` says otherwise (`.wav` added), beside an existing file as `name (2).wav`. The answer is
   `{path, seconds, size, format, voice}`. Making a video from it is the sandbox's ffmpeg.
5. **A text is 1,500 characters at most a call** (decided 2026-12-13, arbitrary): about a slide's script; the model
   drifts and clips on long input, and a longer script is spoken in several calls. A call has **60 seconds**.
6. **The voice is `Kore` unless the call names one**, a plain name (`[A-Za-z][A-Za-z0-9_-]{1,39}`); an optional `style`
   (200 characters) goes before the text as "style: text", the way Gemini's speech models take a direction (the way to
   set pace and tone).
7. **qap's own refusal is the box's configuration**, as in the dictation: `X-QAP-Reject` goes to the error notice and the
   conversation is told this server cannot speak now, to pass on and not to work around.
8. **Logged without content**: the session, the character count, the voice, the PCM bytes, the outcome and the time. Not
   the text (a person's material), not the key.

## 3. Alternatives

- **Hand the key to the sandbox** — it cannot reach qap (the wall, qp0028), and a key in a conversation is readable by its
  model and any file it writes. Not chosen.
- **Make the video in docmill** — it would need a second path for the key and for the files (docmill_integration I32),
  for one call that this tool already covers from the conversation. Not chosen; docmill can call the tool through a
  conversation like anything else.
- **A new setup pick for speech** — a screen change for a tool every filebox conversation already has the reason to hold.
  Left for when a conversation needs speech without filebox.
- **Cloud Text-to-Speech** — a second key and a Google API to open; the proposal at control-plane #925 chose qap.

## 4. Consequences

- **The dictation's key now has a second use**, so a cap or revocation at qap affects both; a refusal names which in the
  error notice.
- **A preview model**: its voices and limits may change; the numbers above are to be re-read when it does.
- **Any conversation that picked filebox can ask for speech**, and what it asks costs qap quota. **No call limit of its own — decided 2026-12-14**
  (the person who owns this: not wanted). The dictation shares the key, so heavy speech use can exhaust the quota the dictation
  also draws on; a cap is to be added only if that is seen in practice.
