-- ============================================================
-- Source: db/changelog/v1.0.7/007-rename-chat_quvi_text_store.xml
-- Dialect: PostgreSQL
-- Purpose: chat_quvi_text_store → chat_text_store rename. chat profile 의 분할 텍스트 저장소.
-- ============================================================

BEGIN;

-- ----------------------------------------------------------
-- Changeset: v1.0.7-rename-chat_quvi_text_store-to-chat_text_store
-- ----------------------------------------------------------
ALTER TABLE chat_quvi_text_store RENAME TO chat_text_store;

INSERT INTO chat_quvi_databasechangelog (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, liquibase, deployment_id)
VALUES ('v1.0.7-rename-chat_quvi_text_store-to-chat_text_store', 'claude',
        'db/changelog/v1.0.7/007-rename-chat_quvi_text_store.xml',
        CURRENT_TIMESTAMP, (SELECT COALESCE(MAX(orderexecuted), 0) + 1 FROM chat_quvi_databasechangelog),
        'EXECUTED', NULL, 'sql', '4.29.2', NULL);

COMMIT;
