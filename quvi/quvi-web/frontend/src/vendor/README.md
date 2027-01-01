# src/vendor — web_quvi 에서 복사해 온 파일

web_quvi 는 `main` 에서 지워졌다. quring-web 은 그 자원을 새로 그리거나 새 라이브러리를 들이지 않고 **복사해 갖는다**. 화면 코드는 `@vendor/…` 로 읽는다(`vite.config.ts` 의 alias).

- 배치는 web_quvi `src/main/resources/static/` 의 그것 그대로다 — 복사한 JS 끼리의 상대 import(`./utils.js`·`../../shared-js/…`)가 그대로 걸린다.
- 처음 복사한 것은 main `b4eb3d8b67` 의 파일이다. 이 뒤로는 이 자리의 파일이 원본이다 — web_quvi 쪽 고침을 따라 옮겨 오지 않는다.
- 색 리터럴 검사(`styles/tokens.test.ts`)는 이 디렉토리를 보지 않는다 — 화면 코드가 아니라 가져온 것이다.
- 글꼴의 사용 허락은 곁의 `OFL.txt`, 라이브러리의 것은 각 파일 머리의 주석이다.
- web_quvi 에서 온 라이브러리·글꼴의 이름·버전·라이선스·경로는 `vendor-libraries.json` 이 갖는다 — 파일을 바꾸면 이 목록과 저장소 루트의 `NOTICE` 를 같이 고친다.
- 답 그리기의 `chat-js/chat/markdown-renderer.js` 는 TS 로 옮겨 `session/answer/markdown-renderer.ts` 가 본이다 — 여기 두지 않는다(같은 파일이 둘이면 어느 쪽이 도는지 갈린다).
- web_quvi 의 라이브러리는 모두 여기 있다(`monaco-editor`·`diff`·`qrcode`·`flatpickr`·`exceljs`·`mermaid` 포함) — 싣는 길은 `src/libs.ts`.
- `img/quvi_mark.png` 는 `favicon.ico` 안의 128px 그림이다 — `.ico` 는 `<img>` 로 그리지 못하는 브라우저가 있다.
- `css/libs/flatpickr/flatpickr-theme.css` 는 web_quvi 의 `--editor-*` 이름을 quring-web 토큰으로 바꿔 두었다.
- `excalidraw/THIRD_PARTY_LICENSES.md` 는 화이트보드 라이브러리와 글꼴의 고지다 — 라이브러리는 npm 에서 온다. 버전을 올리면 목록도 고친다.
- `lucide/` 는 web_quvi 에서 온 것이 아니다 — 앱의 아이콘으로 고를 수 있는 Lucide 그림만 골라 담았고, 이름은 Lucide 의 것 그대로다(`contracts/fixtures/app-icons.json`).
