# web_quvi v1.0.7 개명 — raw SQL (PostgreSQL)

브라우저 계층 v1.0.7(2026-06-04)의 표 개명·세션 이전을 Liquibase 없이 손으로 도는 사본.
`web_quvi/src/main/resources/sql/psql/v1.0.7/` 에 있던 것을 옮겼다.

## 왜 남아 있나

quvi 의 `v2.10.0/002-copy-chat-data.xml` 은 `session_message` 가 살아 있으면 기동을 세운다 —
그 형상에서 복사를 강행하면 데이터가 조용히 고아가 되기 때문이다. 그런데 그 배포가 스스로
개명을 마칠 방법이 이제 없다: 브라우저 계층은 DB 에 붙지 않고 자기 Liquibase 도 없다.
**여기 SQL 을 순서대로 한 번 돌리는 것이 그 배포의 유일한 탈출구다.**

```
000-backfill-quvi-workflow-session-id.sql
002-migrate-chat_sessions-to-quvi_session.sql
003-rename-session_message-to-chat_message.sql
004-rename-voc_list-to-chat_voc.sql
005-rename-utterance_recommend.sql
006-rename-user_setting.sql
007-rename-chat_quvi_text_store.sql
```

각 파일은 `BEGIN`/`COMMIT` 한 트랜잭션이다 — 중간에 실패하면 그 파일은 통째로 되돌아가므로 원인을
고친 뒤 **같은 파일부터 다시** 돌리면 된다(앞서 끝난 파일은 건너뛴다). `psql -v ON_ERROR_STOP=1 -f <파일>`
로 돌려야 실패 지점에서 멈춘다. 003 은 `chat_sessions` 와 매핑되지 않는 `session_message` 행(고아 메시지)이
있으면 원본 `session_id` 를 지우기 전에 스스로 중단한다 — 그 행을 정리하거나 옮긴 뒤 다시 돈다.

돌고 나면 quvi 를 다시 기동한다 — 세우던 조건이 풀리고 복사가 이어진다. 축(`universe_id`)
컬럼은 여기서 만들지 않아도 된다: 없으면 quvi 쪽 복사가 `quvi_setting` 에서 지어 넣는다.

## 한계

- **PostgreSQL 전용.** Oracle 배포가 개명 이전이면 이 파일들을 손으로 옮겨 써야 한다.
- 개명 이전 형상 자체가 2026-06-04 이전에 마지막으로 기동한 배포에만 남아 있다.
