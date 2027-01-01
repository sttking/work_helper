# t9d4kq. 말로 입력(dictation)은 그 Universe 의 provider 위에서 이름으로 지정한 받아쓰기 모델이 받아쓴다 — Decision Record

> Date: 2026-10-18
> 영향 도메인: chat_workspace, quvibot, web_quvi

## 1. 맥락 / Context

- Chat 의 작성란과 QuviBot console 은 글로만 받았다. 폰에서는 글을 치는 것보다 말하는 것이 빠르고,
  Gemini·ChatGPT 의 모바일 앱은 마이크가 입력의 첫 자리에 선다. q-play 의 작성란이 먼저 같은 것을
  얻었다(녹음 → 모델이 받아쓴 글 → 작성란의 초안, 보내기는 사람).
- 오디오를 받는 길은 provider 마다 다르다. Gemini 는 언어모델 호출 그대로 오디오를 받는다. OpenAI 꼴
  provider 에는 받아쓰기 전용 wire(Transcriptions, `/v1/audio/transcriptions`)가 있고, gpt 의 Responses 는
  오디오를 받지 않는다. vLLM 에는 Transcriptions 로만 듣는 STT 모델(Whisper·Qwen3-ASR)과 Chat Completions 의
  `input_audio` 로만 듣는 모델(Ultravox·Qwen-Omni)이 함께 올라가고, 모델 목록은 어느 쪽인지 말해 주지 않는다.
- 어느 경우든 받아쓰는 모델은 대개 그 Universe 의 언어모델과 다른 모델이다 — 글만 받는 언어모델을 쓰는 배포가
  흔하고, 같은 provider 에 받아쓰기 모델이 따로 올라간다. quvi 는 한 Universe 에 언어모델 설정 한 벌을
  두고(`Setting` 의 url·model·type), 자격증명은 provider 별 키 파일에서 읽는다.
- quvi 에는 녹음을 두는 자리가 없다 — 대화 첨부도 session 수명의 VM-local scratch 를 잠깐 지나갈 뿐이다
  (`data_layer.md`). 녹음은 사람의 목소리라 첨부보다 민감하다.

## 2. 결정 / Decision

- **받아쓰는 모델은 그 Universe 의 설정 하나 — 받아쓰기 모델 이름 — 가 정한다.** provider·URL·자격증명은 그
  Universe 의 언어모델 것을 그대로 쓰고 이름만 다르다. 이름이 비면 그 Universe 에는 마이크가 없다 — 기본 모델을
  두지 않는다(어느 모델이 오디오를 받는지는 제품이 아니라 배포가 안다). 온도는 0 으로 고정한다.
- **녹음이 가는 wire 는 provider 종류가 정한다.** gemini 는 언어모델과 같은 호출(inlineData), gpt 는
  Transcriptions, vllm 은 Transcriptions 를 먼저 묻고 그 모델이 거절하면(400·404·405·415·422) 같은 녹음을
  Chat Completions 의 `input_audio` 로 보낸다. 그 답은 프로세스 안에서 모델마다 기억해 다음 녹음은 곧장 그
  wire 로 간다. 모델과 무관한 실패(인증·시간 초과·5xx)는 넘기지 않고 그 녹음의 실패다. 그 밖의 provider
  종류에는 마이크가 없다.
- **녹음은 어디에도 남지 않는다.** browser → web_quvi(중계) → quvi → 모델 한 길이고, quvi 는 요청
  본문을 한 번 읽어 모델에 보내고 버린다. 받아쓴 글은 작성란의 초안이다 — 보내기는 사람이 누르고,
  보내기 전의 글은 저장되지 않는다. 받아쓴 글은 작성란의 커서 자리에 들어가며, 녹음 중 버리기(버튼·Esc)는
  아무것도 보내지 않는다.
- **한 녹음은 120초까지, 한 요청은 10 MB 까지 — 둘 다 임의값이다.** q-play 와 같은 값을 쓴다.
- **모델에 주는 지시는 고정이다** — "들리는 대로 받아써라, 언어는 그대로, 필러는 빼고, 설명 없이".
  사람의 말은 오디오이지 prompt 가 아니다.
- **마이크는 두 작성란에 같은 모양으로 선다** — Chat 의 작성란과 QuviBot console(QuviBot 과 Alchemist 가
  같이 쓰는 조각). browser 쪽 구현은 한 파일(`shared-js`)이고 web_quvi 의 중계 경로도 하나다.
  Chat 쪽은 폰 폭에서 버튼이 엄지 크기가 되고, 보낼 것이 없는 동안 마이크가 전송 자리에 선다.

## 3. 근거 / Why

- 받아쓰기 모델 설정을 provider·URL·key 까지 한 벌 더 두면 운영자가 연결을 둘 관리하고 자격증명·연결 테스트가
  두 벌이 된다. 받아쓰기 모델은 대개 같은 provider 에 올라가므로 이름 하나로 충분하다. 언어모델이 Gemini 일
  때만 마이크를 세우는 안(버린 안)은 vLLM·gpt 배포를 모두 빼고, 언어모델이 오디오를 받아도 그 모델로 받아쓰기를
  고정한다.
- vLLM 에서 wire 를 운영자에게 고르게 하지 않는 이유: 같은 이름 칸 하나로 두 종류 모델이 다 서고, 모델 목록이
  어느 쪽인지 말해 주지 않아 운영자도 시험해 봐야 안다. 거절 응답이 그 답이다.
- 되돌리기: 서비스 하나·엔드포인트 하나·`quvi_universe_config` 의 column 하나다.
- 받아쓴 글을 바로 보내지 않는 이유는 q-play 와 같다 — 모델이 잘못 들은 문장이 질의로 나가면 되돌릴 수
  없는 비용(Report 수정)이 생길 수 있다. 사람이 읽고 보낸다.
- 녹음을 저장하지 않는 이유: 저장할 쓸모가 없고(답은 글이다), 둘 자리도 없으며, 목소리는 첨부보다 민감하다.

## 4. 함의 / Consequences

- **`chat_workspace.md`** — I15: 말로 입력은 작성란의 초안을 만들 뿐 보내지 않는다; 마이크의 유무는 그 Universe
  의 받아쓰기 모델 이름이 정한다; 녹음은 남지 않는다. §4 에 작성란의 폰 배치.
- **`quvibot.md`** — §4 첨부와 session 작업 공간: console 의 마이크는 같은 규칙이다.
- **`web_quvi.md`** — §4: 받아쓰기 중계는 upload 중계와 같은 종류의 중계다(저장 없이 흘려보낸다).

## 5. 의도된 비대칭 / 예외

- 연결 테스트·context window 조회는 받아쓰기 모델을 보지 않는다 — 받아쓰기 모델은 녹음이 올 때 처음 불린다.
  이름을 잘못 넣으면 마이크는 서고 녹음마다 받아쓰지 못한다.
- claude·openrouter·vertex 종류에는 이름을 넣어도 마이크가 서지 않는다 — 받아쓰기 wire 를 확인한 provider 만 연다.

## Appendix

### Changelog
- **2026-10-18** — 신규 작성.
