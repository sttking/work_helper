-- Copies the v3.0 trace (Session, Workflow, Node, Generation and the text they own) into the v3.1 tables.
-- Standard SQL only. Safe to run again: a row that is already there is skipped.
--
-- Not copied: NL2SQL result rows (v3.1 keeps them in a table of their own) and every text_store row
-- whose entity_type is not one of the four below. Run 20_verify_trace.sql first and after.
--
-- Every row gets the Universe in stg_v30_universe: the v3.0 trace carries no Universe, and v3.1 shows a
-- turn only to operators standing in its Universe (a turn with none is shown to nobody).

INSERT INTO quvi_session (session_id, user_id, session_start, session_end, session_status, universe_id)
SELECT s.session_id, s.user_id, s.session_start, s.session_end, s.session_status, u.universe_id
FROM stg_v30_session s
CROSS JOIN stg_v30_universe u
WHERE NOT EXISTS (SELECT 1 FROM quvi_session t WHERE t.session_id = s.session_id);

INSERT INTO quvi_workflow (workflow_id, workflow_start, workflow_end, workflow_status, user_id, session_id,
                           workflow_type, universe_id)
SELECT w.workflow_id, w.workflow_start, w.workflow_end, w.workflow_status, w.user_id, w.session_id,
       w.workflow_type, u.universe_id
FROM stg_v30_workflow w
CROSS JOIN stg_v30_universe u
WHERE NOT EXISTS (SELECT 1 FROM quvi_workflow t WHERE t.workflow_id = w.workflow_id);

INSERT INTO quvi_node (node_id, workflow_id, node_name, node_status, node_start, node_end)
SELECT n.node_id, n.workflow_id, n.node_name, n.node_status, n.node_start, n.node_end
FROM stg_v30_node n
WHERE EXISTS (SELECT 1 FROM quvi_workflow w WHERE w.workflow_id = n.workflow_id)
  AND NOT EXISTS (SELECT 1 FROM quvi_node t WHERE t.node_id = n.node_id);

INSERT INTO quvi_generation (id, generation_start, generation_end, model, token_usage, node_id)
SELECT g.id, g.generation_start, g.generation_end, g.model, g.token_usage, g.node_id
FROM stg_v30_generation g
WHERE EXISTS (SELECT 1 FROM quvi_node n WHERE n.node_id = g.node_id)
  AND NOT EXISTS (SELECT 1 FROM quvi_generation t WHERE t.id = g.id);

-- One statement per owner, so a text row follows only an owner that is now in v3.1.
INSERT INTO quvi_text_store (entity_type, entity_id, field_name, seq, content)
SELECT x.entity_type, x.entity_id, x.field_name, x.seq, x.content
FROM stg_v30_text_store x
WHERE x.entity_type = 'SESSION'
  AND EXISTS (SELECT 1 FROM quvi_session o WHERE o.session_id = x.entity_id)
  AND NOT EXISTS (SELECT 1 FROM quvi_text_store t WHERE t.entity_type = x.entity_type
                  AND t.entity_id = x.entity_id AND t.field_name = x.field_name AND t.seq = x.seq);

INSERT INTO quvi_text_store (entity_type, entity_id, field_name, seq, content)
SELECT x.entity_type, x.entity_id, x.field_name, x.seq, x.content
FROM stg_v30_text_store x
WHERE x.entity_type = 'WORKFLOW'
  AND EXISTS (SELECT 1 FROM quvi_workflow o WHERE o.workflow_id = x.entity_id)
  AND NOT EXISTS (SELECT 1 FROM quvi_text_store t WHERE t.entity_type = x.entity_type
                  AND t.entity_id = x.entity_id AND t.field_name = x.field_name AND t.seq = x.seq);

INSERT INTO quvi_text_store (entity_type, entity_id, field_name, seq, content)
SELECT x.entity_type, x.entity_id, x.field_name, x.seq, x.content
FROM stg_v30_text_store x
WHERE x.entity_type = 'NODE'
  AND EXISTS (SELECT 1 FROM quvi_node o WHERE o.node_id = x.entity_id)
  AND NOT EXISTS (SELECT 1 FROM quvi_text_store t WHERE t.entity_type = x.entity_type
                  AND t.entity_id = x.entity_id AND t.field_name = x.field_name AND t.seq = x.seq);

INSERT INTO quvi_text_store (entity_type, entity_id, field_name, seq, content)
SELECT x.entity_type, x.entity_id, x.field_name, x.seq, x.content
FROM stg_v30_text_store x
WHERE x.entity_type = 'GENERATION'
  AND EXISTS (SELECT 1 FROM quvi_generation o WHERE o.id = x.entity_id)
  AND NOT EXISTS (SELECT 1 FROM quvi_text_store t WHERE t.entity_type = x.entity_type
                  AND t.entity_id = x.entity_id AND t.field_name = x.field_name AND t.seq = x.seq);
