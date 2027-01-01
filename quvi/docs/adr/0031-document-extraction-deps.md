# 0031. 비정형 EK 문서 추출 의존성 — pypdf + docx2txt — Decision Record

> ⚠️ **Partially superseded by ADR [`0116`](0116-ek-parsing-and-ingestion-move-into-quvi.md)** (2026-08-25) — 추출기가 pypdf·docx2txt(engine) 에서 PDFBox·POI XWPF(quvi in-process) 로 바뀌었고 `POST /document/extract` 는 사라졌다. **선택 기준은 그대로 유효하다** — 네이티브 확장 0 · air-gap · 작은 의존 트리. 바뀐 것은 그 기준을 적용할 런타임이며, "nuitka 벤더링 비용"이라는 §3 의 부등호는 JVM 에 존재하지 않는다. §5(약함 신호)도 유효.
> Date: 2026-06-24
> 영향 도메인: docs/spec/knowledge.md (I18)

## 1. 맥락 / Context

비정형 EK origin(pdf/docx)은 추출(I18)이 미구현이라, `inspectDocument` 가 클라이언트가
보낸 본문을 그대로 저장·반환했다 — pdf/docx 는 base64(TUI)·UTF-8 디코드 깨짐(웹챗)으로
들어와 Alchemist 입력이 mojibake 였다. 추출은 무거운 바이너리 파싱이라
구조화 EK(xlsx→DuckDB)와 같은 범주로 **engine 책임**이고, engine 은 nuitka 컴파일·보수적
의존성·air-gap 규율(루트 `CLAUDE.md`) 아래 있다. 후보였던 **markitdown** 은 거대한
transitive 트리 + native + 일부 network-coupled 라 이 규율과 충돌했다.

## 2. 결정 / Decision

비정형 문서 추출 의존성은 **경량 타깃 조합**으로 간다:

- **pdf → `pypdf`** (순수 Python)
- **docx → `docx2txt`** (순수 Python, stdlib `zipfile`+`xml.etree` — lxml 의존 없음)

markitdown 및 통합 추출기는 **기각**. `python-docx`(docx)도 **기각** — `lxml`(native C)
의존이라 duckdb 처럼 nuitka vendor 복사 + `--nofollow-import-to` 가 필요한데, docx2txt 는
그게 0 이다. 추출기는 engine `/document/extract` 엔드포인트로 노출하고, quvi 는
`DocumentEngineClient` 로 호출한다. `.txt/.md/.json` 등 평문은 추출 없이 quvi 가 직행한다.

## 3. 근거 / Why

- **벤더링 비용이 부등호를 결정.** pypdf·docx2txt 는 순수 Python 이라 nuitka
  `--follow-imports` 가 그대로 흡수한다 — **새 native vendor 복사가 0**. python-docx 를
  택했으면 lxml 을 sqlglot/duckdb 처럼 별도 vendor 해야 했다. 추출 품질 차이(docx2txt 는
  표/heading 구조가 거칠다)보다 빌드·air-gap 단순성이 이 시점엔 우선이다.
- **air-gap 안전.** 두 라이브러리 모두 오프라인 포맷 파서로 네트워크 호출이 없다(markitdown
  의 일부 network-coupled 경로와 대조).
- **lite 제외(부가 기능).** 두 라이브러리는 `requirements.txt`(full)에 둔다 — EK 는 yaja(ML)와
  마찬가지로 부가 기능이라 core(=lite 빌드)에서 빠진다. core 는 SQL semantic engine(sqlglot)
  그 자체다. (초판은 "EK 추출은 코어 기능"이라며 `requirements-core.txt` 에 뒀으나 2026-06-25
  정정 — Changelog 참조.)
- **점진적.** 품질이 부족하다고 측정되면 docx 만 python-docx 로 upgrade(lxml 벤더링 동반).
  추출본의 영속/지위도 측정 후 후속.

## 4. 함의 / Consequences

- **`knowledge.md`** — I18 을 "부분 구현"에서 "pdf=pypdf, docx=docx2txt 로 구현,
  추출 약함(스캔 PDF 등)은 명시 신호" 로 갱신. 평문은 추출 비대상.
- **빌드 flavor.** EK 의존성은 `requirements.txt`(full)에만 둔다. nuitka lite 빌드는
  `--nofollow-import-to` 로 EK 라우터/의존성(duckdb·extract)을 빼고, `main.py` 의 `INCLUDE_EK`
  가 라우터 등록을 게이트한다(predict 패턴과 동일) → **lite ⟹ EK 미지원(EK 필요 시 full 배포)**.
  cloud CI 는 일반 `Dockerfile`(requirements.txt=full)로만 빌드하므로 운영 무영향.

## 5. 의도된 비대칭 / 예외

- 텍스트 레이어 없는 스캔 PDF·이미지 docx 는 추출이 약하거나 비어 있다 — 빈 텍스트를 정상인
  척 반환하지 않고 `{extracted: false, reason}` 로 **명시 신호**한다. OCR/멀티모달 read-path
  는 별개 축으로 범위 밖.

## Appendix

### Changelog
- **2026-06-24** — 신규 작성. 문서 추출 구현과 함께 채택.
- **2026-06-25** — EK 는 core 가 아니라 부가 기능으로 정정. EK 의존성(duckdb/openpyxl/pypdf/
  docx2txt)을 `requirements-core.txt`→`requirements.txt`(full) 로 이동, nuitka lite 에서 제외
  (`--nofollow-import-to` + `main.py` `INCLUDE_EK` 게이트, quvi 통합테스트 `@Tag("engine-ek")`
  제외). §3 의 "EK 추출은 코어 기능" 전제 철회 — core = SQL semantic engine 그 자체.
- **2026-08-25** — **대체됨 by ADR 0116.** 비정형 추출이 quvi in-process(PDFBox·POI)로 옮겨가면서
  `pypdf`·`docx2txt` 와 `POST /document/extract` 가 사라졌다. §4 의 빌드 flavor 조항 중 문서 추출
  몫(`--nofollow-import-to=pypdf/docx2txt/routers.extract_router/service.document`)도 함께 사라진다 —
  `INCLUDE_EK` 게이트 자체는 정형 EK 가 아직 engine 에 있어 남아 있다.
