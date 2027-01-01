# 0027. 비신뢰 파일 파싱/추출의 격리 수준 — in-process 하드닝(채택) / sandbox(보류) — Decision Record

> ⚠️ **Partially superseded by ADR [`0116`](0116-ek-parsing-and-ingestion-move-into-quvi.md)** (2026-08-25) — 결정(in-process 하드닝 채택 · sandbox 보류)은 유지되고 **근거 둘이 바뀐다**. ① XXE 가 "lxml 부재라 확인 기반 충족" 에서 명시 설정 + 테스트로 잠그는 계약이 됐다 — 의존성 트리의 우연이 계약 자리에 앉아 있었다. ② 압축폭탄 가드가 "미구현 residual" 에서 이관의 **전제 조건**으로 승격됐고 docx 경로는 구현됐다(xlsx 는 여전히 미구현). 아래 §5 ③ 을 그 범위로 읽을 것.
> Date: 2026-06-29
> 영향 도메인: docs/spec/knowledge.md (I18)

## 1. 맥락 / Context

업로드된 비신뢰 파일을 파서/추출기에 먹이는 것(I18 추출·I17 구조화 적재)은 가장 넓은 공격면 중
하나다 — XXE·압축폭탄·SSRF·파서 DoS/CVE.
engine 은 내부망(quvi-net)에 있어 SSRF 가 내부 서비스·cloud metadata(169.254.169.254)로 닿고,
pdf→pypdf·docx→docx2txt 추출은 2026-06-25(PR #767)부터 live 다(구조화 xlsx 는 그 전부터 live).

(1) "격리 *수준*" 은 두 후보로 열려 있었다:

- **in-process 하드닝** — 같은 프로세스 안에서 파서 설정·입력 상한으로 막기(XML entity off·
  decompression bound·egress 차단). ⚠ 함정: 파서 라이브러리의 네이티브 메모리 버그, 프로세스 경계
  egress 는 못 막는다 — 설정으로 닫히는 건 *논리* 면뿐.
- **별도 sandbox** — 추출을 격리 프로세스/제한 컨테이너(seccomp·cgroup·no-network)로 분리. ⚠ 함정:
  engine 은 nuitka 컴파일·단일 모듈 서버·quvi co-located(I25)라 sandbox 가 빌드·배포 토폴로지·air-gap
  을 건드린다(비용/가능을 측정해야).

## 2. 결정 / Decision

**격리 수준 = in-process 하드닝을 채택**한다. 추출/적재는 다음 격리 계약 하에서 수행한다:

- **XXE off** — XML external entity/DTD 비활성. *확인* 기반(가정 금지).
- **추출기 egress 차단** — 추출기·적재기가 실행하는 read 연결의 network egress 차단(SSRF off).
- **압축폭탄 상한** — 압축 해제 후 총량·압축비·엔트리 수 상한(업로드 byte 게이트와 별개 축).
- **입력·부하 상한** — PDF 페이지 캡, xlsx 행수 캡, ingest/extract 동시성 세마포어.
- **실패 시 신호** — 폭탄·악성·timeout 으로 실패하면 거부 + 신호(silent 금지).

**별도 sandbox 는 보류**(기각 아님 — deferred). 파서 공격면이 충분히 커지기 전까지 도입하지 않는다.

**이 PR 은 *방향* 만 확정하고 in-process 가드의 구현은 보류한다(코드 변경 0).** 위 격리 계약은
지향 contract 이며, 현 코드는 아직 그것을 구현하지 않는다 — 미구현분(압축폭탄 가드·read 연결 egress
차단)은 §5 의 live known-exposure 로 명시 보류한다(silent 금지). 구현은 후속 PR.

## 3. 근거 / Why

- **sandbox 가 *추가로* 닫는 면의 현재 가치가 낮다.** in-process 대비 sandbox 만의 이득은 ① 네이티브
  파서 메모리버그/RCE 격리 ② OS 레벨 egress 차단인데, 현 파서가 pypdf·docx2txt·openpyxl(**lxml
  미설치**)로 **전부 순수 Python**이라 네이티브 C 공격면이 작다(ADR 0025 가 lxml 회피를 택한 결과가
  XXE-off 까지 공짜로 가져왔다). 또 engine 은 외부 비노출·인증 사용자 채널이라 위협이 precautionary
  (관측된 공격이 아니라 분석으로 드러난 표면).
- **sandbox 비용이 부등호를 결정.** nuitka 단일모듈·air-gap·quvi co-located(I25) 위에 격리
  프로세스/컨테이너를 얹으면 빌드·배포 토폴로지·IPC·운영 복잡도가 크게 는다. 이득(위)이 작은 지금
  그 비용은 정당화되지 않는다.
- **in-process 는 새 의존성 0 으로 논리 면을 닫을 수 있다(저비용·실현성 근거).** decompression 가드는
  stdlib `zipfile`, egress 차단은 DuckDB `SET enable_external_access=false` 로 구현하면 외부 의존성 없이
  닫힌다. XXE 는 lxml 부재로 stdlib `xml.etree`(expat)가 **현재도 기본 안전**(확인 기반) — defusedxml
  등 추가 불필요(보수 deps·nuitka 정합). 이 저비용성이 in-process 채택을
  정당화하지만, 가드 *구현* 자체는 본 PR 범위 밖(보류, §4).

## 4. 함의 / Consequences

- **`knowledge.md`** — I18 에 격리 계약 + residual known-exposure 를 하위 불릿으로 정착.
  in-process 로 닫는 축(XXE off·egress·decompression·실패 신호)과 sandbox-deferred residual
  (네이티브버그 격리·OS-egress)을 구분해 명시. §1 헤더 changelog 동기화.
- **engine 코드(구현 예정 — 현 PR 미포함)** — 후속 PR 에서 압축폭탄 정적 가드(stdlib `zipfile`,
  `utils/upload_guard.py` 신규 예정)를 `service/duckdb/ingest_service.py`(xlsx 적재 전)·
  `service/document/extract_service.py`(docx)에 걸고, `query`/`query_stream` read 연결에
  `enable_external_access=false` egress 차단을 추가한다(ingest 연결은 temp CSV read_csv 정당 경로라
  제외 — 의도된 비대칭). pdf 페이지 상한도 함께. **새 의존성 없음.** 구현 전까지는 §5 의 live
  known-exposure.
- **검증(구현 시)** — quvi integration test 가 실제 engine 컨테이너로 압축폭탄/거대입력 거부를 HTTP 로
  확인(boundary purpose). engine 자체 테스트는 추가하지 않는다(루트 `CLAUDE.md` 테스트 정책).

## 5. 의도된 비대칭 / residual

in-process 가 *구조적으로* 못 닫는 두 축은 accepted residual 로 남긴다 — **오직 sandbox 만 닫는다**:

- **① 네이티브 파서 메모리버그/RCE 격리** — 설정으로 닫히는 건 논리 면뿐. C 레벨 메모리 손상은 별도
  프로세스 격리만 가둔다(현재 순수 Python 파서라 면이 작음).
- **② OS 레벨 egress 차단** — in-process 의 egress 차단은 라이브러리·DuckDB 설정 수준("부탁")이라
  CVE 가 그를 우회하면 못 막는다. no-network namespace 같은 OS 벽은 sandbox 만 세운다.

또한 decompression 정적 가드는 central directory 선언 크기를 신뢰하므로 중첩/겹침 zip 변종을 못
막고, 세밀한 per-parse time/mem bound 도 in-process 에선 입력·동시성 상한으로 *간접* bound 일 뿐이다.

- **③ in-process 가드 자체가 현재 미구현(이 PR 코드 0).** 위 두 축(①②)은 *구현해도* sandbox 만
  닫는 구조적 residual 이지만, 그와 별개로 **압축폭탄 가드·read 연결 egress 차단이 아직 코드에
  없어** xlsx·docx 압축폭탄과 agent SQL 의 read_csv/ATTACH/httpfs egress 는 **구현 전까지 live
  known-exposure** 다. XXE 만은 lxml 부재로 현재도 사실상 안전(확인 기반). 이 줄이 코드 보류의
  정직성 앵커 — 후속 PR 이 ①② 를 제외한 논리 면을 닫으면 해소된다.

**sandbox 재검토(=이 결정 재평가) 트리거**: (a) 멀티테넌트/인터넷 노출 업로드 도입, (b) 네이티브 파서
의존성 추가(lxml·이미지 디코더 등 — 의존성=공격면), (c) 실제 incident. 충족 시
신규 sandbox ADR 로 본 결정을 후속/대체한다.

## Appendix

### Changelog
- **2026-06-29** — 신규 작성. 격리 수준 결정 — in-process 하드닝 채택, sandbox 보류.
- **2026-06-29** — 가드 코드(upload_guard·ingest·extract egress) 제거, *방향 결정 / 구현 보류* 로
  정정(option A). 미구현 가드는 §5 ③ live known-exposure 로 명시. 결정·근거·재검토 트리거는 유지.
- **2026-08-25** — **개정됨 by ADR 0116.** 비정형 추출이 quvi 로 이관되며 이 ADR 의 두 근거가 갱신됐다.
  (1) **XXE** — §3 이 "현 의존성에선 추가 설정 불요(확인)" 라고 적은 것은 계약이 아니라 의존성 트리의
  우연이었다. 이제 quvi 쪽 XML 경로는 하드닝 팩토리를 지나고 "업로드 하나로 로컬 파일이 추출 텍스트에
  실려 나가지 않는다" 를 테스트가 잠근다. (2) **압축폭탄** — §5 ③ 이 live exposure 로 남겨 둔 가드가
  docx(OOXML) 경로에는 구현됐다. xlsx 는 engine 에 남아 있어 그대로 exposure 다.
  (3) **격리 판정 정정** — §3 이 든 프로세스 경계는 방향이 거꾸로였다. engine 은 root, 자격증명을 쥔
  quvi 는 appuser 이고 둘은 같은 컨테이너다(ADR 0049) — 파싱을 engine 에 두는 것은 기밀성 통제가
  아니었다. 이관은 권한 강등이며, 실제로 후퇴하는 것은 가용성 축 하나다(engine 의 `oom_score_adj` 방패).
