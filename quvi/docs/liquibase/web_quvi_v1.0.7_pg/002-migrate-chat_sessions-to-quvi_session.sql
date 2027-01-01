-- ============================================================
-- Source: db/changelog/v1.0.7/002-migrate-chat_sessions-to-quvi_session.xml
-- Dialect: PostgreSQL
-- Purpose: chat_sessions (chat_quvi 시절 thread metadata) 데이터를 quvi_session 으로 복제.
--          supervisor migration 으로 thread owner 가 quvi 로 이동 (web_quvi.md §5).
--          chat_sessions 자체는 보존 (drop 안 함).
-- ============================================================

BEGIN;

-- ----------------------------------------------------------
-- Changeset: v1.0.7-migrate-chat_sessions-to-quvi_session
-- session_question 은 chat_quvi v1.0.3 에서 dropColumn → chat_quvi_text_store SESSION
-- entity_type 으로 이전됨. STRING_AGG 로 backfill.
-- ----------------------------------------------------------

INSERT INTO quvi_session
    (session_id, user_id, domain_name, session_start, session_end, session_question, session_status)
SELECT s.session_id, s.user_id, s.domain_name, s.session_start, s.session_end,
       (SELECT STRING_AGG(t.content, '' ORDER BY t.seq)
          FROM chat_quvi_text_store t
         WHERE t.entity_type = 'SESSION'
           AND t.entity_id = CAST(s.id AS VARCHAR)
           AND t.field_name = 'sessionQuestion'),
       s.session_status
  FROM chat_sessions s
 WHERE NOT EXISTS (
       SELECT 1 FROM quvi_session q WHERE q.session_id = s.session_id
 );

INSERT INTO chat_quvi_databasechangelog
    (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, liquibase, deployment_id)
VALUES
    ('v1.0.7-migrate-chat_sessions-to-quvi_session', 'claude',
     'db/changelog/v1.0.7/002-migrate-chat_sessions-to-quvi_session.xml',
     CURRENT_TIMESTAMP,
     (SELECT COALESCE(MAX(orderexecuted), 0) + 1 FROM chat_quvi_databasechangelog),
     'EXECUTED', NULL, 'sql', '4.29.2', NULL);

COMMIT;
