-- Staging copies of the v3.0 trace tables for SQL Server, created in the NEW (v3.1) database.
-- Same as ../00_create_staging.sql except TIMESTAMP (a row version on SQL Server) is DATETIME2.
-- Fill them from the v3.0 database, then run ../10_transfer_trace.sql.

CREATE TABLE stg_v30_universe (
    universe_id NUMERIC(19, 0) NOT NULL
);

CREATE TABLE stg_v30_session (
    session_id     VARCHAR(255) NOT NULL,
    user_id        VARCHAR(100) NOT NULL,
    domain_name    VARCHAR(100),
    session_start  DATETIME2 NOT NULL,
    session_end    DATETIME2,
    session_status VARCHAR(20) NOT NULL
);

CREATE TABLE stg_v30_workflow (
    workflow_id     VARCHAR(4000) NOT NULL,
    workflow_start  DATETIME2 NOT NULL,
    workflow_end    DATETIME2,
    workflow_status VARCHAR(4000),
    user_id         VARCHAR(100),
    session_id      VARCHAR(255),
    workflow_type   VARCHAR(100)
);

CREATE TABLE stg_v30_node (
    node_id     VARCHAR(4000) NOT NULL,
    workflow_id VARCHAR(4000) NOT NULL,
    node_name   VARCHAR(255),
    node_status VARCHAR(4000),
    node_start  DATETIME2,
    node_end    DATETIME2
);

CREATE TABLE stg_v30_generation (
    id               VARCHAR(255) NOT NULL,
    generation_start DATETIME2 NOT NULL,
    generation_end   DATETIME2,
    model            VARCHAR(255),
    token_usage      VARCHAR(4000),
    node_id          VARCHAR(255)
);

CREATE TABLE stg_v30_text_store (
    entity_type VARCHAR(30) NOT NULL,
    entity_id   VARCHAR(255) NOT NULL,
    field_name  VARCHAR(30) NOT NULL,
    seq         INTEGER NOT NULL,
    content     VARCHAR(4000)
);
