-- Same as ../20_verify_trace.sql with LEN in place of LENGTH, which SQL Server does not have.
-- Read-only checks. Run before 10_transfer_trace.sql (the "must be 0 / 1" lines) and again after it
-- (staged rows that did not arrive).

-- Before: must be exactly 1 — the Universe every transferred row will carry.
SELECT COUNT(*) AS universe_rows_must_be_1 FROM stg_v30_universe;

-- Before: must be 0 each. v3.1 ids hold 255 characters, v3.0 ids held 4000; a longer id cannot be copied.
SELECT COUNT(*) AS workflow_ids_over_255 FROM stg_v30_workflow WHERE LEN(workflow_id) > 255;
SELECT COUNT(*) AS node_ids_over_255 FROM stg_v30_node WHERE LEN(node_id) > 255 OR LEN(workflow_id) > 255;
SELECT COUNT(*) AS workflow_status_over_50 FROM stg_v30_workflow WHERE LEN(workflow_status) > 50;

-- Before: should be 0. A node whose workflow, or a generation whose node, is not staged is skipped.
SELECT COUNT(*) AS nodes_without_workflow FROM stg_v30_node n
WHERE NOT EXISTS (SELECT 1 FROM stg_v30_workflow w WHERE w.workflow_id = n.workflow_id);
SELECT COUNT(*) AS generations_without_node FROM stg_v30_generation g
WHERE NOT EXISTS (SELECT 1 FROM stg_v30_node n WHERE n.node_id = g.node_id);

-- After: staged rows that are not in v3.1. Each must be 0.
SELECT COUNT(*) AS sessions_missing FROM stg_v30_session s
WHERE NOT EXISTS (SELECT 1 FROM quvi_session t WHERE t.session_id = s.session_id);
SELECT COUNT(*) AS workflows_missing FROM stg_v30_workflow w
WHERE NOT EXISTS (SELECT 1 FROM quvi_workflow t WHERE t.workflow_id = w.workflow_id);
SELECT COUNT(*) AS nodes_missing FROM stg_v30_node n
WHERE NOT EXISTS (SELECT 1 FROM quvi_node t WHERE t.node_id = n.node_id);
SELECT COUNT(*) AS generations_missing FROM stg_v30_generation g
WHERE NOT EXISTS (SELECT 1 FROM quvi_generation t WHERE t.id = g.id);

-- After: staged text whose owner is staged, but that is not in v3.1. Must be 0.
SELECT COUNT(*) AS text_rows_missing FROM stg_v30_text_store x
WHERE ((x.entity_type = 'SESSION' AND EXISTS (SELECT 1 FROM stg_v30_session o WHERE o.session_id = x.entity_id))
    OR (x.entity_type = 'WORKFLOW' AND EXISTS (SELECT 1 FROM stg_v30_workflow o WHERE o.workflow_id = x.entity_id))
    OR (x.entity_type = 'NODE' AND EXISTS (SELECT 1 FROM stg_v30_node o WHERE o.node_id = x.entity_id))
    OR (x.entity_type = 'GENERATION' AND EXISTS (SELECT 1 FROM stg_v30_generation o WHERE o.id = x.entity_id)))
  AND NOT EXISTS (SELECT 1 FROM quvi_text_store t WHERE t.entity_type = x.entity_type
                  AND t.entity_id = x.entity_id AND t.field_name = x.field_name AND t.seq = x.seq);

-- Information: staged text of the four owner kinds whose owner is not staged. Skipped on purpose.
SELECT COUNT(*) AS text_rows_without_owner FROM stg_v30_text_store x
WHERE x.entity_type IN ('SESSION', 'WORKFLOW', 'NODE', 'GENERATION')
  AND NOT ((x.entity_type = 'SESSION' AND EXISTS (SELECT 1 FROM stg_v30_session o WHERE o.session_id = x.entity_id))
        OR (x.entity_type = 'WORKFLOW' AND EXISTS (SELECT 1 FROM stg_v30_workflow o WHERE o.workflow_id = x.entity_id))
        OR (x.entity_type = 'NODE' AND EXISTS (SELECT 1 FROM stg_v30_node o WHERE o.node_id = x.entity_id))
        OR (x.entity_type = 'GENERATION' AND EXISTS (SELECT 1 FROM stg_v30_generation o WHERE o.id = x.entity_id)));

-- After: copied turns with no Universe. Must be 0.
SELECT COUNT(*) AS workflows_without_universe FROM quvi_workflow w
WHERE w.universe_id IS NULL AND EXISTS (SELECT 1 FROM stg_v30_workflow s WHERE s.workflow_id = w.workflow_id);
