-- ============================================================
-- Source: db/changelog/v1.0.7/006-rename-user_setting.xml
-- Dialect: PostgreSQL
-- Purpose: user_setting → chat_user_setting rename. 컬럼 그대로.
-- ============================================================

BEGIN;

-- ----------------------------------------------------------
-- Changeset: v1.0.7-rename-user_setting-to-chat_user_setting
-- ----------------------------------------------------------
ALTER TABLE user_setting RENAME TO chat_user_setting;

INSERT INTO chat_quvi_databasechangelog (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, liquibase, deployment_id)
VALUES ('v1.0.7-rename-user_setting-to-chat_user_setting', 'claude',
        'db/changelog/v1.0.7/006-rename-user_setting.xml',
        CURRENT_TIMESTAMP, (SELECT COALESCE(MAX(orderexecuted), 0) + 1 FROM chat_quvi_databasechangelog),
        'EXECUTED', NULL, 'sql', '4.29.2', NULL);

-- ----------------------------------------------------------
-- Changeset: v1.0.7-rename-sequence-user_setting
-- ----------------------------------------------------------
ALTER SEQUENCE seq_user_setting RENAME TO seq_chat_user_setting;

INSERT INTO chat_quvi_databasechangelog (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, liquibase, deployment_id)
VALUES ('v1.0.7-rename-sequence-user_setting', 'claude',
        'db/changelog/v1.0.7/006-rename-user_setting.xml',
        CURRENT_TIMESTAMP, (SELECT COALESCE(MAX(orderexecuted), 0) + 1 FROM chat_quvi_databasechangelog),
        'EXECUTED', NULL, 'sql', '4.29.2', NULL);

COMMIT;
