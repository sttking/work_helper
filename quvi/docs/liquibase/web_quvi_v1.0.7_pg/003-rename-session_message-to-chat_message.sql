-- ============================================================
-- Source: db/changelog/v1.0.7/003-rename-session_message-to-chat_message.xml
-- Dialect: PostgreSQL
-- Purpose: session_message → chat_message rename + session_id BIGINT→VARCHAR 변환
--          (chat_sessions.id → chat_sessions.session_id 외부 참조로 전환).
-- 전제: 002 의 chat_sessions → quvi_session INSERT 가 끝나 있어야 한다 (lookup 키 사용).
--       chat_sessions 자체는 drop 안 함 — 본 SQL 의 lookup 도 가능.
-- ============================================================

BEGIN;

-- ----------------------------------------------------------
-- Changeset: v1.0.7-drop-fk-session_message
-- ----------------------------------------------------------
ALTER TABLE session_message DROP CONSTRAINT IF EXISTS fk_session_message_session_id;

INSERT INTO chat_quvi_databasechangelog (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, liquibase, deployment_id)
VALUES ('v1.0.7-drop-fk-session_message', 'claude',
        'db/changelog/v1.0.7/003-rename-session_message-to-chat_message.xml',
        CURRENT_TIMESTAMP, (SELECT COALESCE(MAX(orderexecuted), 0) + 1 FROM chat_quvi_databasechangelog),
        'EXECUTED', NULL, 'sql', '4.29.2', NULL);

-- ----------------------------------------------------------
-- Changeset: v1.0.7-add-session_message-session_id_str
-- ----------------------------------------------------------
ALTER TABLE session_message ADD COLUMN session_id_str VARCHAR(255);

INSERT INTO chat_quvi_databasechangelog (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, liquibase, deployment_id)
VALUES ('v1.0.7-add-session_message-session_id_str', 'claude',
        'db/changelog/v1.0.7/003-rename-session_message-to-chat_message.xml',
        CURRENT_TIMESTAMP, (SELECT COALESCE(MAX(orderexecuted), 0) + 1 FROM chat_quvi_databasechangelog),
        'EXECUTED', NULL, 'sql', '4.29.2', NULL);

-- ----------------------------------------------------------
-- Changeset: v1.0.7-update-session_message-session_id_str
-- ----------------------------------------------------------
UPDATE session_message
   SET session_id_str = (SELECT cs.session_id FROM chat_sessions cs WHERE cs.id = session_message.session_id);

INSERT INTO chat_quvi_databasechangelog (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, liquibase, deployment_id)
VALUES ('v1.0.7-update-session_message-session_id_str', 'claude',
        'db/changelog/v1.0.7/003-rename-session_message-to-chat_message.xml',
        CURRENT_TIMESTAMP, (SELECT COALESCE(MAX(orderexecuted), 0) + 1 FROM chat_quvi_databasechangelog),
        'EXECUTED', NULL, 'sql', '4.29.2', NULL);

-- 원본 bigint session_id 는 행과 세션을 잇는 유일한 키다 — 매핑 못 한 행이 있으면 지우기 전에 멈춘다.
-- (chat_sessions 행이 없는 고아 메시지는 정리하거나 옮긴 뒤 다시 돈다.)
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM session_message WHERE session_id_str IS NULL) THEN
        RAISE EXCEPTION 'session_message 에 chat_sessions 와 매핑되지 않은 행이 있다 — 전체 롤백';
    END IF;
END $$;

-- ----------------------------------------------------------
-- Changeset: v1.0.7-drop-session_message-session_id-bigint
-- ----------------------------------------------------------
ALTER TABLE session_message DROP COLUMN session_id;

INSERT INTO chat_quvi_databasechangelog (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, liquibase, deployment_id)
VALUES ('v1.0.7-drop-session_message-session_id-bigint', 'claude',
        'db/changelog/v1.0.7/003-rename-session_message-to-chat_message.xml',
        CURRENT_TIMESTAMP, (SELECT COALESCE(MAX(orderexecuted), 0) + 1 FROM chat_quvi_databasechangelog),
        'EXECUTED', NULL, 'sql', '4.29.2', NULL);

-- ----------------------------------------------------------
-- Changeset: v1.0.7-rename-session_message-session_id_str
-- ----------------------------------------------------------
ALTER TABLE session_message RENAME COLUMN session_id_str TO session_id;
ALTER TABLE session_message ALTER COLUMN session_id SET NOT NULL;

INSERT INTO chat_quvi_databasechangelog (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, liquibase, deployment_id)
VALUES ('v1.0.7-rename-session_message-session_id_str', 'claude',
        'db/changelog/v1.0.7/003-rename-session_message-to-chat_message.xml',
        CURRENT_TIMESTAMP, (SELECT COALESCE(MAX(orderexecuted), 0) + 1 FROM chat_quvi_databasechangelog),
        'EXECUTED', NULL, 'sql', '4.29.2', NULL);

-- ----------------------------------------------------------
-- Changeset: v1.0.7-rename-session_message-id-to-message_id
-- ----------------------------------------------------------
ALTER TABLE session_message RENAME COLUMN id TO message_id;

INSERT INTO chat_quvi_databasechangelog (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, liquibase, deployment_id)
VALUES ('v1.0.7-rename-session_message-id-to-message_id', 'claude',
        'db/changelog/v1.0.7/003-rename-session_message-to-chat_message.xml',
        CURRENT_TIMESTAMP, (SELECT COALESCE(MAX(orderexecuted), 0) + 1 FROM chat_quvi_databasechangelog),
        'EXECUTED', NULL, 'sql', '4.29.2', NULL);

-- ----------------------------------------------------------
-- Changeset: v1.0.7-rename-table-session_message
-- ----------------------------------------------------------
ALTER TABLE session_message RENAME TO chat_message;

INSERT INTO chat_quvi_databasechangelog (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, liquibase, deployment_id)
VALUES ('v1.0.7-rename-table-session_message', 'claude',
        'db/changelog/v1.0.7/003-rename-session_message-to-chat_message.xml',
        CURRENT_TIMESTAMP, (SELECT COALESCE(MAX(orderexecuted), 0) + 1 FROM chat_quvi_databasechangelog),
        'EXECUTED', NULL, 'sql', '4.29.2', NULL);

-- ----------------------------------------------------------
-- Changeset: v1.0.7-rename-sequence-session_message
-- ----------------------------------------------------------
ALTER SEQUENCE seq_session_message RENAME TO seq_chat_message;

INSERT INTO chat_quvi_databasechangelog (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, liquibase, deployment_id)
VALUES ('v1.0.7-rename-sequence-session_message', 'claude',
        'db/changelog/v1.0.7/003-rename-session_message-to-chat_message.xml',
        CURRENT_TIMESTAMP, (SELECT COALESCE(MAX(orderexecuted), 0) + 1 FROM chat_quvi_databasechangelog),
        'EXECUTED', NULL, 'sql', '4.29.2', NULL);

COMMIT;
