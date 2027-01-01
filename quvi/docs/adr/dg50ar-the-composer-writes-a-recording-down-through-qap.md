# dg50ar. The composer writes a recording down through qap, with a Gemini model — Decision Record

> Partly superseded 2026-10-23 by [w4n8tq](w4n8tq-a-dictation-waits-ten-seconds-and-keeps-what-it-could-not-write-down.md): decision 8's "the person is asked to say it again" — the screen keeps a recording that did not become text to try again, and waits at most 10 s for it. The rest stands.

> ⚠️ **Partially superseded by ADR [h7sm2q](h7sm2q-the-recording-bar-can-send-what-it-writes-down-as-a-choice-beside-finishing.md)** (2026-10-25) — decision 4 and §3's "auto-send after transcription": 끝내기 still leaves the text as a draft, and the recording bar's 보내기 sends it once the whole text is in, as the person's choice for that recording; a recording that does not become text sends nothing.

> **Outcome 2026-12-11 (#1344):** production writes recordings down with `gemini-3.5-transcribe` through the Vertex-backed
> key; all eight acceptance cases passed on production, SMART included; and the design stays one model, one request —
> decision 3's and decision 10's updates of that date.

> Date: 2026-10-18
> Affects: `../spec/console_chat.md`(I50) · `../spec/claude_agent_harness.md`(§1) · `../cp_share/deployment.md` · `server/src/config/stt.properties.ts` · `server/src/modules/webchat/WebChatTranscribeService.ts` · `server/src/controllers/web-chat.controller.ts` · `web/src/chat/composer.tsx` · `web/src/chat/api.ts`

## 0. Summary / TL;DR

The chat composer gets a microphone (#1283). A recording made in the browser goes to the app, the app sends it to
**qap** — the company's LLM proxy — as one `generateContent` call to a general Gemini model with the audio inline, and
the text comes back into the composer **at the caret, not sent**: the person reads it and sends it as typed text. The
feature is on only where the box holds a qap virtual key; without one the microphone is not shown. The key travels in a
header, never in a URL. One recording runs at most 120 seconds and one call carries at most 10 MB of audio; both are
arbitrary. A refusal by qap itself is a configuration fault and goes to the error notice; anything else is a failure of
that one recording. None of this touches the Claude harness: the audio and the key never enter a conversation sandbox.

## 1. Context

- **Every LLM call of the app goes to claude** through the harness, and `claude_agent_harness.md` §1 records that the
  dependency on external LLM credentials at boot is zero — the early LangQv/Gemini gateway path was replaced by claude's
  one-shot shape. Claude takes no audio input, and the slot accounts are Claude Code OAuth logins, not API keys; there is
  nothing in the harness to write speech down with.
- **Speech input has become good enough to want.** The phone keyboards and the Gemini app write Korean down well since
  Google's dedicated transcription model rolled out (2026-08-26), and the console chat has no microphone at all — the
  web, the server and the specs have no recorder and no transcription code (checked 2026-10-18).
- **qap is the company's door to external LLMs.** It is a transparent proxy with fixed relay paths — the OpenAI and
  Anthropic wires, Gemini's native `/v1beta/models/{model}:generateContent`, `/keys`, `/v1/models` — that swaps a virtual
  key for the real one and passes the body through untouched. A virtual key is bound to a provider, a model allowlist,
  a source-IP allowlist and a request cap at issue time, and its trace keeps usage, not bodies. The company has Gemini
  credit to spend.
- **Gemini's dedicated transcription model is not reachable through qap.** It is called through the Interactions API
  and the Files API, and qap relays neither (daquv-core/qap#10). qap's generic `/relay/{suffix}` is capped at 256 KiB
  and 15 seconds, not for audio. The general Gemini models take audio inline in `generateContent` (`inlineData`,
  base64, `audio/webm` among the accepted types, 20 MB per request, 32 tokens a second of audio), and qap spec 0009
  fixes that inline base64 passes through unconverted.
- **The harness has a rule worth keeping**: nothing of a credential reaches a sandbox, and a conversation turn is the
  only thing that talks to a model. A microphone is a step *before* the turn — it produces the text the person sends.

## 2. Decision

1. **Speech-to-text only, through qap, from the app server.** The app gains one external LLM credential again — a qap
   virtual key — scoped to this one use: writing a recording down. The call leaves the app server's box (the slot), not
   a sandbox and not the runner; the audio goes app → qap → Google and nowhere else, is not stored and is not logged.
   `claude_agent_harness.md` §1's "zero external LLM credentials" stays true of **claude's** calls; this record is the
   named exception beside it.
2. **The key goes in the `x-goog-api-key` header, never `?key=`**, so no URL, access log, proxy log or trace carries it.
3. **A general Gemini model with the audio inline, until qap relays the Interactions API.** The model is an environment
   variable (`QPLAY_STT_MODEL`, default `gemini-3.8-flash`) and the key's model allowlist names the same one; when qap
   relays `/v1beta/interactions` (qap#10), the dedicated transcription model is a change of that variable and of the
   call's shape, not of this decision. The instruction to the model is fixed — write down what is heard, drop fillers,
   output the text only — at temperature 0 with the lowest thinking level.
   **Update 2026-10-22 (#1344).** qap relays `POST /v1beta/interactions` since 2026-10-18 (qap#10, closed; PR #11,
   `a4cb8a8`), so the dedicated model `gemini-3.5-transcribe` is reachable for Gemini `api_key` keys; whether it takes
   inline audio there has not been checked with a real key (qap#10). The variable is **not** changed yet: it waits on
   the measurement of decision 9 and on a side-by-side check (§2-10). `low` is also the lowest level
   `gemini-3.8-flash` offers — it has no `minimal` ([thinking](https://ai.google.dev/gemini-api/docs/thinking),
   2026-10-22) — so less thinking for short recordings has no room on this model.
   **Update 2026-11-09 (#1344).** The dedicated model is reached through `generateContent`, the call q-play already
   makes, not the Interactions API: Google's generateContent transcription guide (read 2026-11-09) serves
   `gemini-3.5-transcribe` there, configured by `audioTranscriptionConfig`, so the shape changes and the route does not.
   The key's model allowlist, where it has one, must include the model `QPLAY_STT_MODEL` names; the production key
   as issued (checked 2026-11-09) allows every model with no limits, and its upstream is Vertex (a Google service
   account), so qap sends the call to Vertex's `v1` `…/locations/global/publishers/google/models/<model>:generateContent`
   with the body unchanged. The request follows the model's family, read from `QPLAY_STT_MODEL`: a model named
   `…-transcribe` (`gemini-3.5-transcribe`) gets the audio inline and `generationConfig.audioTranscriptionConfig`
   `{mode: SMART}` only — no instruction, temperature or `thinkingConfig`, because its model page lists thinking as
   not supported and the transcription guide configures it through that setting alone; SMART drops fillers as the
   instruction asked, and the language is auto-detected because people mix Korean with English terms. Any other model
   keeps the request above unchanged. The answer is read the same way for both: the first candidate's text parts, or —
   only where there are none — an `audioTranscription` part's text or words (the guide's answer when timestamps or
   speakers are on); a thought part reads as nothing; an answer whose parts are all of kinds neither reads, or whose
   words none read, is a failure of the recording, not "nothing heard". Not tried with a real call, and not settled
   by Vertex's documentation (read 2026-11-10): Vertex's model page lists `global` and GenerateContent as supported
   and shows inline bytes in its SDK examples (WAV), but its `v1` GenerationConfig reference does not list
   `audioTranscriptionConfig` — the setting appears only in the SDK examples — so whether Vertex `v1` accepts it and
   SMART (marked Experimental there), whether it takes WebM/Opus for this model, and whether the answer carries
   `usageMetadata` are open until the first call. The product owner chose (2026-11-09,
   #1344) to try the model in production for a couple of days by switching the variable, read against the 2026-11-03
   timing lines, instead of decision 10's developer-clip comparison.
   **Update 2026-12-11 (#1344, outcome).** The switch was made: control-plane sets `QPLAY_STT_MODEL` to
   `gemini-3.5-transcribe` on the app box (`host_vars/q-play-app.yml`, 2026-11-10), and the call goes through the
   Vertex-backed key unchanged. Production answered what the documentation left open: the timing lines of 2026-12-04
   to 12-06, read by the product owner on 2026-12-07, hold 52 calls, all `model=gemini-3.5-transcribe`, none failed.
   So Vertex `v1` takes this request — the audio inline and `audioTranscriptionConfig` — and the parser reads its
   answer. What those lines do not say: the recorder's format (the line has no MIME type, so whether Safari's
   `audio/mp4` or Firefox's `audio/ogg` was among them is unknown) and whether the answer carries `usageMetadata`
   (not reported with the numbers). SMART on Vertex, case K3 of #1344's acceptance set:

   | | |
   |---|---|
   | Test date | 2026-12-10 |
   | Method | assisted synthetic-audio playback through the production dictation interface |
   | Spoken script | `회의를 세 시에, 아니 네 시에 잡아 줘.` |
   | Production transcription | `회의를 4시에 잡아줘.` |
   | Result | PASS — all five semantic acceptance criteria met |
   | Not captured | the latency and the request–response evidence (the DevTools Response and Timing, the server's timing line) |

   Against the script, the text keeps the corrected time and drops the replaced one and `아니`.

   **The other seven cases, production, 2026-12-11** (Chrome, about 20:04 KST; the same assisted playback; #1344's
   frozen fixture set, synthetic clips with recorded md5s, scored with the set's own `check.py`). The seven were
   recorded one after another into one composer, without clearing it. The accumulated text was split at each case's
   first words into seven parts, which joined back with single spaces give the whole text, so nothing fell outside a
   case. Each part was scored on its own. Seven requests for seven recordings, so each text came back on its first try.

   | Case | What it tests | Composer text (as returned) | Checks | Departures from the expected text |
   |---|---|---|---|---|
   | K1 | short Korean | `오늘 배포 상태 알려줘.` | **PASS** 5/5 | `알려 줘` → `알려줘` (spacing) |
   | K2 | Korean fillers (SMART) | `내일 오전 회의 자료를 팀 채널에 올려줘.` | **PASS** 7/7 | spoken `음, 그러니까, 어,` all dropped; `올려 줘` → `올려줘` |
   | K4 | Korean with English terms, a number | `GitHub에서 PR 2107이 main 브랜치에 merge 됐는지 확인하고 결과를 슬랙으로 알려줘.` | **PASS** 7/7 | spoken `메인`, `머지` came back in Latin script (`main`, `merge 됐는지`); spoken English `Slack` came back as `슬랙` |
   | K5 | long Korean (~45 s) | all seven sentences present; the full text is in #1344 | **PASS** 11/11, CER 4.8 % | `두 시`, `다섯 시` → `2시`, `5시`; the spoken `첫째는 …, 둘째는 …, 셋째는 … 개선이야.` came back as a numbered list on its own lines (`1. 연결 풀 설정 점검` / `2. …` / `3. 야간 배포 절차 개선`), without the ordinals and the ending `이야`, with blank lines before and after; one comma dropped |
   | E1 | short English | `Please check whether the staging deploy is finished.` | **PASS** 5/5 | `has finished` → `is finished` |
   | E2 | English fillers and a self-correction (SMART) | `Send the quarterly report to the design team on Tuesday.` | **PASS** 6/6 | `Um, so, uh,` dropped; `on Monday. No, sorry,` dropped, `Tuesday` kept |
   | E3 | English date, time, count | `Set a reminder for December 15th at 3:30 p.m. and invite 12 people.` | **PASS** 6/6 | spoken numbers written as `15th`, `3:30`, `12`; one comma dropped |

   So on this upstream SMART is applied. It drops spoken fillers in Korean and English (K2, E2), and it resolves a
   spoken self-correction in both (K3, E2). It writes numbers as digits, and it detects Korean or English for each
   recording without a language code. It also does more than drop fillers:
   - it restructured an enumeration into a numbered list with line breaks (K5);
   - it chose the script of mixed-language terms itself (K4);
   - it changed one English verb (E1).

   None of these changed what the checks look for. With 끝내기 the person reads the draft before sending (decision 4);
   h7sm2q's 보내기 sends it without that look. These changes are recorded here as what SMART does, not as failures.

   **Not tested** (deferred 2026-12-11): Safari's `audio/mp4` and Firefox's recorder formats, and a near-silent
   recording (expected: an empty result, not an error). The 12-11 run was in Chrome, whose recorder gives the
   composer's first choice, `audio/webm` with Opus.
4. **The text lands in the composer at the caret; it is not sent.** The person reads what was heard and presses send as
   for typed text; a misheard sentence costs a correction, not a conversation turn.
5. **One recording runs at most 120 seconds, and one call carries at most 10 MB of audio — both arbitrary (decided
   2026-10-18).** The screen stops the recorder at the cap; the route stops reading at the byte cap before the body is
   held whole, as the upload route does. Opus from a browser recorder is well under 1 MB for the longest recording;
   the byte cap guards against a crafted upload, and base64 growth keeps the whole request under Gemini's 20 MB.
6. **The feature is on only where the key is set** (`QPLAY_QAP_GEMINI_KEY`, the same way as `QPLAY_ACCESS_TOOLS_KEY`): the
   route refuses and the screen shows no microphone otherwise. The value must be a qap virtual key (`qap_…`): the wire
   is Google's own, so a Gemini key would work against Google's address and take the call out of qap's trace, quota
   and revocation; the name says qap and provider (one qap key is bound to one upstream), and anything else turns the
   feature off. The screen learns it from the start-state call, with the
   recording cap.
7. **The key is placed by hand in the box's `auth/.env`.** `deployment.md`'s contract already says the secrets there
   are placed by hand except quartermaster's two; this adds a row and asks nothing of control-plane. Moving it under
   control-plane's secrets is a later decision there. The key's IP allowlist holds the egress address the slot box shows
   qap (`GET /keys`, `caller.source_ip`, after issue).
8. **qap's own refusal is this box's configuration fault.** The `X-QAP-Reject` header names it (the key, its model
   allowlist, its IP allowlist, its cap); it goes to the error notice with the reason, and the person is told the
   feature cannot be used now. A blocked, cut, empty or unreadable answer without that header is a failure of the one
   recording: the person is asked to say it again, and nothing is notified.

9. **Each call leaves one timing line, with numbers only (#1344).** `[webchat] 받아쓰기 시간` with how it ended, the model,
   the recording's seconds as the screen reports them, the audio's and the request's bytes, the time to qap's response
   headers (sending, qap and Google's processing, not told apart from the app), the time to read the body, the total,
   and the token counts in Gemini's `usageMetadata`. No person, no text, no audio, no header, no body — the line exists
   to tell latency against length, and nothing in it is the person's. The screen's seconds are the browser's word, used
   for this line only. One line per call that is tried; a call not made (the feature off) leaves none.
10. **Routing — proposed, not implemented (2026-10-22, #1344).** Measure first. If the time is flat across recording
   length, keep the one call (nothing to route). If it grows with length, compare `gemini-3.5-transcribe` through
   Interactions against the current model on the same self-recorded clips, through qap, outside production, and switch
   the one variable if it is faster at equal or better Korean accuracy — fewer moving parts than routing by length or a
   draft-then-replace pass, and the model this record already meant to move to. Routing by duration, a streamed answer
   (`streamGenerateContent`, relayed) and a fast draft replaced later stay candidates only if that does not meet the
   goal; any threshold they need is set here with its measured reason. Text while the person is still speaking needs
   the Live API's WebSocket, which qap does not relay — out of reach today. What needs people: an operator adds a
   second model to the qap key's allowlist before a comparison; the comparison makes billable calls and is run by a
   developer on approval, never with a person's recording.
   **Update 2026-11-09 (#1344).** The comparison is replaced by a production trial (decision 3's update): the variable
   is switched for a couple of days and the timing lines are read against the 2026-11-03 ones. Recordings still go
   app → qap → the model only and are kept nowhere.
   **Update 2026-12-11 (#1344, outcome).** The trial ran (decision 3's update). Against the 2026-11-03 lines:

   | | 2026-11-01 11:50 UTC to 11-03 | 2026-12-04 to 12-06 |
   |---|---|---|
   | Model | `gemini-3.8-flash` | `gemini-3.5-transcribe` |
   | Calls | 20 | 52 |
   | Failed | 2, both the first try's 10 s timeout (one at 5–15 s, one at 30–60 s) | 0 |
   | Time read | the total (`totalMs`), p50 and p90 per group | the qap round trip, median per group; no p90 and no count per group reported |
   | Median by recording length | 0–5 s: no call · 5–15 s (8 calls): 3.5 s · 15–30 s (5): 4.1 s · 30–60 s (6): 4.5 s · 60–120 s (1): 5.4 s | under 5 s: 0.8 s · 5–15 s: 1.0 s · 15–40 s: 1.3 s · 40–120 s: 1.8 s |
   | Recording lengths | 6.1–79.5 s, median 16.4 s (the 18 that succeeded) | not reported |

   What it supports, and what it does not:
   - Only the 5–15 s group has the same edges in both; its median fell from 3.5 s to 1.0 s. The other groups' edges
     differ, the baseline had no recording under 5 s and one over 60 s, and the trial's counts per group are unknown.
   - The two times are not the same field. In the baseline the total and the qap round trip differed by the few ms
     of reading the body, so that does not explain the gap.
   - Neither window is a controlled sample: different weeks, people, sentences and lengths, and 20 calls against 52.
     The trial window also holds the meeting recorder's 30 s segments (#2007, merged 2026-12-03, ADR m7rk4q), which go
     through the same call and leave the same line; the line does not tell a segment from a dictation.
   - Reliability is not shown to differ. 0 failures in 52 is consistent with a failure rate up to about 7 %, and
     2 in 20 with anything from about 1 % to 32 % (95 %, exact binomial intervals).
   - The server's time grows little with length: the group medians rise by 1.0 s from the shortest group to the
     longest. That is read off group medians; no per-call fit (the 2026-11-03 stop rule's ~20 ms per recorded second)
     and no p90 by group (its 60–120 s p90 ≤ 10 s) has been computed for the trial.
   - All of it is the server's time. What the person waits from stopping to seeing the text has not been measured for
     either model; the browser's request times below cover part of it, for this model only.

   **Browser request timings, production, 2026-12-11** (about 20:04 KST; #1344's acceptance, a person running it).
   The seven remaining fixtures of #1344's frozen set (K1, K2, K4, K5, E1, E2, E3; synthetic clips of 4–48 s) were
   played aloud into the production composer in Chrome, as seven separate recordings, each transcript kept in the
   composer before the next. Chrome DevTools' Network panel showed seven `transcribe` requests, each answered with
   HTTP 201, taking, in the order they were made: 1.620, 1.320, 0.877, 2.240, 1.240, 1.190 and 1.450 s (mean 1.42 s,
   median 1.32 s, 0.877–2.240 s).
   - These are **browser network-request durations**: from the request leaving the browser to its answer arriving,
     so they include the upload and the server's whole handling. They are neither the server's time (the table
     above) nor what the person waits from stopping to seeing the text, which also holds assembling the recording
     before the request and putting the text in after it.
   - **HTTP 201 is not a transcription's success.** The route answers 201 for a failure too (`{ok: false, error}`).
     That seven texts came back is shown by the composer: all seven cases are in it and passed (decision 3's update),
     from seven requests.
   - **No time is tied to a fixture.** The order of play is known only in part (K5 before K4). The composer holds the
     texts in the order K2, E2, K1, K5, K4, E1, E3, which agrees with that. But where each text lands follows the
     caret, so that order is not taken as the order of play. Which request was which case — including whether the
     slowest, 2.240 s, was the 48 s K5 — is not established. The server's timing lines for that window (`recSec`)
     can settle it.
   - Seven synthetic recordings by one person in one browser, one sitting: a sample, not a distribution.

   **One model, one request stays** (accepted by the implementer, 2026-12-11). Routing by length has nothing to
   route: one model serves every length, its longest group's median is 1.8 s, and no other model has been measured
   faster at any length on our traffic. A
   streamed answer (`streamGenerateContent`) could shorten only the wait after the server holds the whole recording,
   under 2 s at the median. Text while the person speaks (`gemini-3.5-transcribe-live`) is a different feature that
   needs a WebSocket qap does not relay; it and a `gemini-4-hydrogen` comparison stay proposals (#1344, 2026-12-07),
   not something these numbers call for. The question is opened again only by a measurement. These are
   **provisional investigation triggers, not requirements**: each one, when met, starts an investigation of its
   cause, recorded here, and does not by itself require routing, streaming or a draft-then-replace pass. The numbers
   are arbitrary (2026-12-11), to be revised as the lines accumulate:
   - over at least 50 calls, the 40–120 s group's p90 is above 10 s (the first try's limit);
   - over at least 50 calls, more than 5 % failed;
   - the product owner judges the wait a person sees, measured in #1344's acceptance runs, not to meet the goal.

   SMART holds on Vertex (decision 3's update); had it not, that would have changed decision 3's request or the key's
   upstream, not this.

## 3. Alternatives

- **The browser's own speech recognition (`SpeechRecognition`).** No server code at all — but it is Chrome's, absent in
  Firefox, sends the audio to Google under the browser's terms rather than the company's key, gives no choice of
  model and no control of quality, and its Korean results are the reason people wanted something better. Rejected.
- **Claude.** Takes no audio. Rejected on fact.
- **The dedicated transcription model now.** Better and cheaper per minute, but reachable only through the Interactions
  and Files APIs, which qap does not relay (qap#10). Starting there would have put a qap change on the critical path of
  a microphone button. Deferred to a variable change (decision 3).
- **A Google API key straight from the app.** Skips qap's model and IP allowlists, its cap and its usage trace, and
  puts a real provider key on the box. Rejected: the company routes LLM calls through qap for those reasons.
- **Auto-send after transcription.** One press fewer, but a misheard sentence becomes a conversation turn that costs a
  stop and a correction, and the person never sees what the model heard. Rejected (decision 4).
- **Keep the recording as an attachment of the sent message.** Nothing reads it afterwards, and it is the person's
  voice. Rejected: the audio is written down and dropped.
- **A longer cap, or none.** Gemini takes hours of audio; a chat message does not. 120 seconds is the length of a long
  spoken request, and the recorder's cap is the one number a person meets. Arbitrary, kept small.

## 4. Consequences

- An external LLM credential is back on the app server's box, for one use — the `x-goog-api-key` header of one route.
  Its blast radius is qap's: the key's allowlists and cap, revocable from the qap console.
- Cost is Gemini's audio pricing on the company credit: 1,920 tokens a minute of audio at the general model's input
  price, on the order of a tenth of a cent a minute (2026-10-18 list price; measure in qap's trace rather than trust
  this line later).
- The microphone depends on qap being up; when it is not, the person gets "cannot be used now" and types instead. No
  retry, no queue.
- Two arbitrary numbers (120 s, 10 MB) live in the properties class; a change is a code change, with this record as the
  place to say why.
- The key is one more secret placed by hand on the box, outside control-plane's management, until control-plane
  decides otherwise.
- When qap relays the Interactions API, the model and the call's shape change in one service; the route, the screen and
  this decision do not. (qap does since 2026-10-18; see decision 3's update.)
- The timing line adds one log line per recording on the app's log (decision 9); it is the evidence decision 10 waits on.
  It was read for both models (2026-11-03, 2026-12-07); decision 10's 2026-12-11 update is what it settled. The code's
  default model is still `gemini-3.8-flash`; production names the dedicated one through control-plane.
