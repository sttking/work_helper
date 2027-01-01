-- ============================================================
-- Source: db/changelog/v1.0.7/000-backfill-quvi-workflow-session-id.xml
-- Dialect: PostgreSQL
-- Purpose: chat_quvi.workflow.session_id 를 quvi_workflow.session_id 로 backfill.
--          supervisor migration 시 누락된 매핑을 채워 admin/history workflow 목록 +
--          chat sidebar 발화이력 표시 회복.
-- 전제: chat_quvi 시절 workflow 테이블 + quvi_workflow 테이블 모두 존재.
-- ============================================================

BEGIN;

-- ----------------------------------------------------------
-- Changeset: v1.0.7-backfill-quvi-workflow-session-id
-- ----------------------------------------------------------

UPDATE quvi_workflow
   SET session_id = (
       SELECT w.session_id
         FROM workflow w
        WHERE w.workflow_id = quvi_workflow.workflow_id
   )
 WHERE session_id IS NULL
   AND EXISTS (
       SELECT 1 FROM workflow w2
        WHERE w2.workflow_id = quvi_workflow.workflow_id
          AND w2.session_id IS NOT NULL
   );

INSERT INTO chat_quvi_databasechangelog
    (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, liquibase, deployment_id)
VALUES
    ('v1.0.7-backfill-quvi-workflow-session-id', 'claude',
     'db/changelog/v1.0.7/000-backfill-quvi-workflow-session-id.xml',
     CURRENT_TIMESTAMP,
     (SELECT COALESCE(MAX(orderexecuted), 0) + 1 FROM chat_quvi_databasechangelog),
     'EXECUTED', NULL, 'sql', '4.29.2', NULL);

COMMIT;
