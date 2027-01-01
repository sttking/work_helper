-- Staging copies of the v3.0 trace tables, created in the NEW (v3.1) database.
-- Same columns as v3.0, so a table copy tool of any DBMS can fill them as they are.
-- PostgreSQL, MySQL and Oracle run this file; SQL Server runs mssql/00_create_staging.sql instead
-- (its TIMESTAMP is a row version, not a time).
-- Fill them from the v3.0 database, then run 10_transfer_trace.sql.

CREATE TABLE stg_v30_universe (
    universe_id NUMERIC(19, 0) NOT NULL
);

CREATE TABLE stg_v30_session (
    session_id     VARCHAR(255) NOT NULL,
    user_id        VARCHAR(100) NOT NULL,
    domain_name    VARCHAR(100),
    session_start  TIMESTAMP NOT NULL,
    session_end    TIMESTAMP,
    session_status VARCHAR(20) NOT NULL
);

CREATE TABLE stg_v30_workflow (
    workflow_id     VARCHAR(4000) NOT NULL,
    workflow_start  TIMESTAMP NOT NULL,
    workflow_end    TIMESTAMP,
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
    node_start  TIMESTAMP,
    node_end    TIMESTAMP
);

CREATE TABLE stg_v30_generation (
    id               VARCHAR(255) NOT NULL,
    generation_start TIMESTAMP NOT NULL,
    generation_end   TIMESTAMP,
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
