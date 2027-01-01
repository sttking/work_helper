# kz7n3w. A dictation is as long as the person speaks, and is written down in pieces while they speak — Decision Record

⚠️ **Partially superseded by ADR [anp73e](anp73e-inside-the-console-one-voice-takes-all-speech-and-writes-words-down.md)** (2026-12-28) — the composer's dictation is gone. No cap by default and the cutting into pieces stand, for speaking into another program.

> Date: 2026-12-28
> Decision: The composer's dictation has no cap unless the deployment sets one. The screen takes the microphone's samples, cuts them at
>   pauses into pieces of 15 to 30 s, and has each written down while the person speaks. A piece that fails keeps its sound on the screen.
> Rejected: raising 120 s to a larger number — the wait after the end grows with the length and one failure loses all of it; restarting the
>   browser's recorder for every piece (m7rk4q does) — sound between two recorders is lost, or heard twice when they overlap; cutting one
>   compressed recording on the server — a piece of WebM cannot be cut without decoding it, and all of it arrives only at the end; the Live
>   transcription model — another wire and a session of its own, ten minutes long, for a text the person reads only at the end
> Affects: `../spec/orchestrator_adapter.md` (AGH-I28) · `../spec/sandbox.md` (`features.dictation`) · quring only: the console (`dg50ar`, `m7rk4q`) stays as it is

## 1. Context

A dictation ended at 120 s, and a request carried at most 10 MB. Both were arbitrary ([dg50ar](dg50ar-the-composer-writes-a-recording-down-through-qap.md)
decision 5, [t9d4kq](t9d4kq-dictation-uses-a-named-model-on-the-universes-provider.md)). People who think aloud speak for longer. The
limits that are real, read 2026-12-28:

| Where | Limit | Source |
|---|---|---|
| `gemini-3.5-transcribe` | 1 hour of audio a request | model page, aistudio.google.com/docs/models/gemini-3.5-transcribe |
| Gemini, audio inline | 20 MB a request, base64 included (the audio page; the file input page says 100 MB) | aistudio.google.com/docs/audio, /docs/file-input-methods |
| OpenAI Transcriptions | 25 MB a file; do not split in the middle of a sentence | developers.openai.com/api/docs/guides/speech-to-text |
| qap | none of its own: the body is read whole | `internal/proxy/proxy.go` |
| qap's front server | 25 MB | control-plane `ansible/roles/qap_edge` |
| quring-web to quring-agent | 15 MB | `quvi.web.agent-max-request-size` |
| a customer's nginx | 1 MB unless raised | nginx's default `client_max_body_size` |

## 2. Decision

- **No cap by default.** `QUVI_AGENT_DICTATION_MAX_SECONDS` sets one; 0 is none, as for attachments. The screen keeps it, as it did.
- **Cut the samples, not the recorder.** The audio thread hands over every sample; the cut falls between two of them. Pieces go as WAV,
  16 kHz, 16-bit, one channel, which all three wires take: 32 KB a second.
- **15 to 30 s, at a pause of 0.4 s.** Both arbitrary within a bound: 30 s is 960,044 bytes, under the 1 MB of a front server nobody
  configured. Somebody who does not pause is cut at the quietest 0.1 s, which lies between syllables.
- **Three at a time**, each waited for 30 s (both arbitrary), so that an outage's backlog does not arrive at once.
- **A failed piece does not take the others with it**, and nothing goes into the composer with a hole the person was not told of.

## 3. Consequences

- The wait after the end is that of the last piece, whatever the length.
- A piece reaches the model before the person has decided to keep the recording. Discarding used to mean that nothing had left the
  browser; past 15 s it no longer does. quring stores none of it either way.
- A piece is heard without the ones before it, so a word whose spelling depends on earlier speech may be written differently.
- One dictation is one call for each 15 to 30 s in the provider's usage and in a relay's request quota.
- A browser needs AudioWorklet (Chrome 66, Firefox 76, Safari 14.1). Without it there is no microphone.
- Leaving the conversation's screen drops the recording, as before. With longer recordings that costs more.
  ([w4t8hv](w4t8hv-leaving-the-screen-ends-a-dictation-and-keeps-what-was-said.md) changed this: the words stay.)
