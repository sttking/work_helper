# 0070. 외부 origin 의 이동·rename — identity 를 잇는다 (폴러 등록 직전 재매칭)

> Date: 2026-08-03
> 영향 도메인: knowledge (I27 retire 절 — "이동·rename 은 소멸이 아니다", GATE① 보증 등급 강화). 관련: [[0045-ek-unattended-lifecycle-poller-retire-audit]](폴러·retire 를 세운 결정 — 이 ADR 이 그 사이에 재매칭 단계를 끼운다), [[0069-ek-google-sheet-origin-axis-removal]](좌표가 원문 바이트 하나로 단일화돼 재매칭이 성립).

## 1. 맥락 / Context

외부 live-mirror origin 은 **경로**로 원천을 가리킨다(S3 object key / FS 상대 경로). 그래서 파일을
옮기거나 이름을 바꾸면:

1. 옛 자리는 not-found → liveness probe 가 gone streak 을 올리고, 연속 N회(기본 3)에서 retire.
2. 새 자리는 폴러(Track C)의 discover 에서 **미등록(NEW) 후보**로 떠 새 origin 으로 등록된다.

즉 **내용이 한 글자도 안 바뀌었는데 origin 이 갈린다.** 옛 origin 에 걸린 digest 는 membership 이
끊긴 채 은퇴 제안(escalation)으로 admin 큐에 쌓이고, 새 origin 은 무인 bootstrap 이 digest 를 한 벌 더
저작한다. 폴더 정리 한 번이면 도메인 전체가 이 상태가 된다.

[[0045-ek-unattended-lifecycle-poller-retire-audit]] 이 "무인 대량 수집은 삭제/rename 이 일상"이라고
적으면서도 rename 을 소멸과 같은 등급으로 처리한 것이 이 갭의 출처다.

## 2. 결정 / Decision

**같은 연결 안에서, 사라지는 중인 origin 과 내용이 일치하는 신규 후보가 유일하면 origin identity 를
잇는다** — 새 origin 을 만들지 않고 옛 origin 의 `source_ref` 만 새 위치로 갈아끼우고 gone streak 을
리셋한다(`OriginRematchService`).

- **판정 위치 = 폴러의 등록 직전.** retire 시점이 아니다.
- **모호하면 잇지 않는다.** 내용이 같은 후보가 0개거나 2개 이상이면 그냥 신규 등록으로 보낸다.
- **잇더라도 `name`·`kind`·digest membership·DuckDB 테이블은 건드리지 않는다.** 원천 파일명이 바뀌어도
  origin 이름은 그대로다.
- **은퇴한 origin 은 되살리지 않는다.** 대상은 `retired_at IS NULL AND gone_streak > 0` 뿐이다.
- **평상시 비용 0.** 같은 연결에 사라지는 중인 origin 이 하나도 없으면 후보를 **읽지도 않는다** —
  이 게이트가 없으면 폴러가 도는 모든 NEW 후보마다 원천 fetch 가 한 번씩 더 붙는다.

## 3. 근거 / Why

**(a) 왜 retire 시점이 아니라 폴러 등록 직전인가.** Assayer 한 tick 의 순서가
`refresh → retire sweep → poller` 이고 retire 는 연속 N회 grace 뒤다. 그래서 **파일이 옮겨진 첫 tick 에
옛 origin 은 아직 활성**(`goneStreak=1`)인데 새 파일은 **이미 그 tick 의 폴러가 등록해버린다.**
"은퇴한 origin 을 나중에 되살린다" 는 경로는 항상 한 발 늦고, 늦게 도착하면 이미 새 origin·새 digest 가
생긴 뒤라 되살리기가 병합 문제로 바뀐다. 등록 앞에 서는 것이 유일하게 단순한 자리다.

**(b) 왜 정확히 1개일 때만인가 — 두 오류의 비대칭.** 오매칭은 **남의 digest 를 엉뚱한 파일에 묶는다**
(조용하고, 되돌리려면 사람이 개입해야 한다). 미매칭은 origin 이 하나 더 생기고 옛 것이 은퇴 제안으로
올라갈 뿐이다 — 시끄럽지만 안전하다. 같은 내용의 파일이 여러 벌 있는 것은 실무에서 드물지 않으므로
(백업·스냅샷·템플릿) 기본값은 보수적이어야 한다.

**(c) 왜 origin 이름을 안 바꾸는가.** 이름은 digest 본문이 origin 을 지목하는 handle 이다(I3·I14 —
내부 id 는 LLM 에 노출되지 않아 이름이 유일한 좌표). 파일명을 따라 갱신하면 **digest 가 가리키던 대상이
조용히 사라진다.** 원천 파일명과 origin 이름이 어긋나는 것은 이 선택의 의도된 결과다.

**(d) 왜 은퇴한 origin 은 제외인가.** 은퇴의 계약이 "이후 refresh·drift·liveness 대상에서 제외"이고,
은퇴 시점에 이미 admin 에게 **은퇴/원본 교체 제안**이 올라가 있다. 무인이 그 제안을 무시하고 되살리면
사람이 판단 중인 상태를 덮는다. 되살리기는 admin 몫으로 남긴다.

**(e) 성립 조건은 좌표 단일화가 만들었다.** 재매칭은 "같은 내용"을 판정할 수 있어야 성립하는데,
[[0069-ek-google-sheet-origin-axis-removal]] 이 checksum 좌표를 **원문 바이트 하나**로 통일하기 전에는
변이별로 좌표가 갈려 있었다. 그래서 이 결정은 0069 뒤에만 가능하다.

## 4. 함의 / Consequences

- **`knowledge.md`** — I27 retire 절에 "이동·rename 은 소멸이 아니다"를 invariant 로 정착.
  재매칭의 세 경계(유일할 때만 / 이름 불변 / 은퇴는 제외)가 함께 들어간다.
- **`OriginAdmissionProvider` seam 확장** — `sourceRefOf(connectionId, ref)` 추가. 후보를 등록 없이
  **읽어보기만** 하는 호출자가 어댑터별 ref 형식을 복제하지 않게 한다(등록 경로도 같은 메서드를 쓴다).
- **Liquibase 없음** — 기존 컬럼(`source_ref`·`gone_streak`·`raw_hash`)만 쓴다.
- **함께 닫은 GATE① 구멍(FS)** — 재매칭이 성립하려면 애초에 "사라졌다/바뀌었다"를 제대로 봐야 한다.
  FS 의 `mtime:size` 토큰은 mtime 을 보존하는 복사·복원(`cp -p`·`rsync --times`·tar)에서 내용이 바뀌어도
  그대로라 GATE① 이 fail-open 이었다. 임계 이하 파일은 내용 해시를 토큰으로 삼는다
  (`quvi.ek.fs-source.hash-probe-max-bytes`, 기본 4MB). **토큰은 여전히 불투명**하고 강도 선택은
  어댑터 안에 갇힌다 — `ensureFresh` 는 FS 를 모른다.
- **함께 닫은 S3 비용 구멍** — HEAD 200 인데 ETag 가 없는 S3 호환 스토리지에서 토큰이 null 이 되어
  **매 probe 마다 객체 전체를 GET** 하고 있었다(로그도 없었다). `Last-Modified:Content-Length` 폴백 +
  셋 다 없을 때 warn.

## 5. 의도된 비대칭 / 예외

- **대화형 등록 경로에는 재매칭을 걸지 않는다.** 사람이 명시적으로 "이 후보를 등록하라"고 지시한
  자리에서 조용히 다른 origin 을 갈아끼우면 결과가 놀랍다. 무인 폴러 한정이다.
- **origin 이름이 원천 파일명과 어긋날 수 있다** — §3(c). 코드만 보면 불일치로 보이지만 의도다.
- **FS 의 보증 등급이 파일 크기에 따라 갈린다.** 임계 초과 파일은 여전히 메타 토큰이고 그 한계도
  계약의 일부다(I27). 토큰 접두어(`h:`/`m:`)로 어느 모드인지 드러난다.

## Appendix

### Changelog
- **2026-08-03** — 신규 작성. 결정·구현 동시(`OriginRematchService` + 폴러 접점 + FS probe 토큰 강도 +
  S3 ETag 폴백).
