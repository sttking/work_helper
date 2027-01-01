-- ============================================================
-- Source: db/changelog/v1.0.7/005-rename-utterance_recommend.xml
-- Dialect: PostgreSQL
-- Purpose: utterance_recommend → chat_utterance_recommend rename + 컬럼 정리 + 신규 컬럼 추가.
-- ============================================================

BEGIN;

-- ----------------------------------------------------------
-- Changeset: v1.0.7-rename-utterance_recommend-to-chat_utterance_recommend
-- ----------------------------------------------------------
ALTER TABLE utterance_recommend RENAME TO chat_utterance_recommend;

INSERT INTO chat_quvi_databasechangelog (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, liquibase, deployment_id)
VALUES ('v1.0.7-rename-utterance_recommend-to-chat_utterance_recommend', 'claude',
        'db/changelog/v1.0.7/005-rename-utterance_recommend.xml',
        CURRENT_TIMESTAMP, (SELECT COALESCE(MAX(orderexecuted), 0) + 1 FROM chat_quvi_databasechangelog),
        'EXECUTED', NULL, 'sql', '4.29.2', NULL);

-- ----------------------------------------------------------
-- Changeset: v1.0.7-rename-chat_utterance_recommend-seq-to-utterance_id
-- ----------------------------------------------------------
ALTER TABLE chat_utterance_recommend RENAME COLUMN seq TO utterance_id;

INSERT INTO chat_quvi_databasechangelog (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, liquibase, deployment_id)
VALUES ('v1.0.7-rename-chat_utterance_recommend-seq-to-utterance_id', 'claude',
        'db/changelog/v1.0.7/005-rename-utterance_recommend.xml',
        CURRENT_TIMESTAMP, (SELECT COALESCE(MAX(orderexecuted), 0) + 1 FROM chat_quvi_databasechangelog),
        'EXECUTED', NULL, 'sql', '4.29.2', NULL);

-- ----------------------------------------------------------
-- Changeset: v1.0.7-rename-chat_utterance_recommend-utterance_contents
-- ----------------------------------------------------------
ALTER TABLE chat_utterance_recommend RENAME COLUMN utterance_contents TO utterance;

INSERT INTO chat_quvi_databasechangelog (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, liquibase, deployment_id)
VALUES ('v1.0.7-rename-chat_utterance_recommend-utterance_contents', 'claude',
        'db/changelog/v1.0.7/005-rename-utterance_recommend.xml',
        CURRENT_TIMESTAMP, (SELECT COALESCE(MAX(orderexecuted), 0) + 1 FROM chat_quvi_databasechangelog),
        'EXECUTED', NULL, 'sql', '4.29.2', NULL);

-- ----------------------------------------------------------
-- Changeset: v1.0.7-rename-chat_utterance_recommend-order_by
-- ----------------------------------------------------------
ALTER TABLE chat_utterance_recommend RENAME COLUMN order_by TO sort_order;

INSERT INTO chat_quvi_databasechangelog (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, liquibase, deployment_id)
VALUES ('v1.0.7-rename-chat_utterance_recommend-order_by', 'claude',
        'db/changelog/v1.0.7/005-rename-utterance_recommend.xml',
        CURRENT_TIMESTAMP, (SELECT COALESCE(MAX(orderexecuted), 0) + 1 FROM chat_quvi_databasechangelog),
        'EXECUTED', NULL, 'sql', '4.29.2', NULL);

-- ----------------------------------------------------------
-- Changeset: v1.0.7-add-chat_utterance_recommend-category
-- ----------------------------------------------------------
ALTER TABLE chat_utterance_recommend ADD COLUMN category VARCHAR(100);

INSERT INTO chat_quvi_databasechangelog (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, liquibase, deployment_id)
VALUES ('v1.0.7-add-chat_utterance_recommend-category', 'claude',
        'db/changelog/v1.0.7/005-rename-utterance_recommend.xml',
        CURRENT_TIMESTAMP, (SELECT COALESCE(MAX(orderexecuted), 0) + 1 FROM chat_quvi_databasechangelog),
        'EXECUTED', NULL, 'sql', '4.29.2', NULL);

-- ----------------------------------------------------------
-- Changeset: v1.0.7-add-chat_utterance_recommend-active
-- ----------------------------------------------------------
ALTER TABLE chat_utterance_recommend ADD COLUMN active BOOLEAN NOT NULL DEFAULT TRUE;

INSERT INTO chat_quvi_databasechangelog (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, liquibase, deployment_id)
VALUES ('v1.0.7-add-chat_utterance_recommend-active', 'claude',
        'db/changelog/v1.0.7/005-rename-utterance_recommend.xml',
        CURRENT_TIMESTAMP, (SELECT COALESCE(MAX(orderexecuted), 0) + 1 FROM chat_quvi_databasechangelog),
        'EXECUTED', NULL, 'sql', '4.29.2', NULL);

-- ----------------------------------------------------------
-- Changeset: v1.0.7-add-chat_utterance_recommend-created_at
-- ----------------------------------------------------------
ALTER TABLE chat_utterance_recommend ADD COLUMN created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP;

INSERT INTO chat_quvi_databasechangelog (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, liquibase, deployment_id)
VALUES ('v1.0.7-add-chat_utterance_recommend-created_at', 'claude',
        'db/changelog/v1.0.7/005-rename-utterance_recommend.xml',
        CURRENT_TIMESTAMP, (SELECT COALESCE(MAX(orderexecuted), 0) + 1 FROM chat_quvi_databasechangelog),
        'EXECUTED', NULL, 'sql', '4.29.2', NULL);

-- ----------------------------------------------------------
-- Changeset: v1.0.7-rename-sequence-utterance_recommend
-- ----------------------------------------------------------
ALTER SEQUENCE seq_utterance_recommend RENAME TO seq_chat_utterance_recommend;

INSERT INTO chat_quvi_databasechangelog (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, liquibase, deployment_id)
VALUES ('v1.0.7-rename-sequence-utterance_recommend', 'claude',
        'db/changelog/v1.0.7/005-rename-utterance_recommend.xml',
        CURRENT_TIMESTAMP, (SELECT COALESCE(MAX(orderexecuted), 0) + 1 FROM chat_quvi_databasechangelog),
        'EXECUTED', NULL, 'sql', '4.29.2', NULL);

COMMIT;
