-- ============================================================
-- Source: db/changelog/v1.0.7/004-rename-voc_list-to-chat_voc.xml
-- Dialect: PostgreSQL
-- Purpose: voc_list → chat_voc rename + 컬럼명 정리 + session_id 컬럼 추가.
-- ============================================================

BEGIN;

-- ----------------------------------------------------------
-- Changeset: v1.0.7-rename-voc_list-to-chat_voc
-- ----------------------------------------------------------
ALTER TABLE voc_list RENAME TO chat_voc;

INSERT INTO chat_quvi_databasechangelog (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, liquibase, deployment_id)
VALUES ('v1.0.7-rename-voc_list-to-chat_voc', 'claude',
        'db/changelog/v1.0.7/004-rename-voc_list-to-chat_voc.xml',
        CURRENT_TIMESTAMP, (SELECT COALESCE(MAX(orderexecuted), 0) + 1 FROM chat_quvi_databasechangelog),
        'EXECUTED', NULL, 'sql', '4.29.2', NULL);

-- ----------------------------------------------------------
-- Changeset: v1.0.7-rename-chat_voc-seq-to-voc_id
-- ----------------------------------------------------------
ALTER TABLE chat_voc RENAME COLUMN seq TO voc_id;

INSERT INTO chat_quvi_databasechangelog (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, liquibase, deployment_id)
VALUES ('v1.0.7-rename-chat_voc-seq-to-voc_id', 'claude',
        'db/changelog/v1.0.7/004-rename-voc_list-to-chat_voc.xml',
        CURRENT_TIMESTAMP, (SELECT COALESCE(MAX(orderexecuted), 0) + 1 FROM chat_quvi_databasechangelog),
        'EXECUTED', NULL, 'sql', '4.29.2', NULL);

-- ----------------------------------------------------------
-- Changeset: v1.0.7-rename-chat_voc-regist_datetime
-- ----------------------------------------------------------
ALTER TABLE chat_voc RENAME COLUMN regist_datetime TO registered_at;

INSERT INTO chat_quvi_databasechangelog (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, liquibase, deployment_id)
VALUES ('v1.0.7-rename-chat_voc-regist_datetime', 'claude',
        'db/changelog/v1.0.7/004-rename-voc_list-to-chat_voc.xml',
        CURRENT_TIMESTAMP, (SELECT COALESCE(MAX(orderexecuted), 0) + 1 FROM chat_quvi_databasechangelog),
        'EXECUTED', NULL, 'sql', '4.29.2', NULL);

-- ----------------------------------------------------------
-- Changeset: v1.0.7-rename-chat_voc-answer_datetime
-- ----------------------------------------------------------
ALTER TABLE chat_voc RENAME COLUMN answer_datetime TO answered_at;

INSERT INTO chat_quvi_databasechangelog (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, liquibase, deployment_id)
VALUES ('v1.0.7-rename-chat_voc-answer_datetime', 'claude',
        'db/changelog/v1.0.7/004-rename-voc_list-to-chat_voc.xml',
        CURRENT_TIMESTAMP, (SELECT COALESCE(MAX(orderexecuted), 0) + 1 FROM chat_quvi_databasechangelog),
        'EXECUTED', NULL, 'sql', '4.29.2', NULL);

-- ----------------------------------------------------------
-- Changeset: v1.0.7-add-chat_voc-session_id
-- ----------------------------------------------------------
ALTER TABLE chat_voc ADD COLUMN session_id VARCHAR(255);

INSERT INTO chat_quvi_databasechangelog (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, liquibase, deployment_id)
VALUES ('v1.0.7-add-chat_voc-session_id', 'claude',
        'db/changelog/v1.0.7/004-rename-voc_list-to-chat_voc.xml',
        CURRENT_TIMESTAMP, (SELECT COALESCE(MAX(orderexecuted), 0) + 1 FROM chat_quvi_databasechangelog),
        'EXECUTED', NULL, 'sql', '4.29.2', NULL);

-- ----------------------------------------------------------
-- Changeset: v1.0.7-rename-sequence-voc_list
-- ----------------------------------------------------------
ALTER SEQUENCE seq_voc_list RENAME TO seq_chat_voc;

INSERT INTO chat_quvi_databasechangelog (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, liquibase, deployment_id)
VALUES ('v1.0.7-rename-sequence-voc_list', 'claude',
        'db/changelog/v1.0.7/004-rename-voc_list-to-chat_voc.xml',
        CURRENT_TIMESTAMP, (SELECT COALESCE(MAX(orderexecuted), 0) + 1 FROM chat_quvi_databasechangelog),
        'EXECUTED', NULL, 'sql', '4.29.2', NULL);

COMMIT;
