package com.daquv.quvi.fixture;

import com.daquv.quvi.entity.AgentType;

/**
 * 테스트 전역 상수
 * 여러 테스트 클래스에서 공통으로 사용하는 하드코딩 값을 한 곳에 모음
 */
public final class TestConstants {

    private TestConstants() {
    }

    // ── User ──
    public static final String USER_ID = "testuser";
    public static final String ADMIN_USER_ID = "adminuser";
    public static final String USER_NAME = "Test User";
    public static final String USER_PASSWORD = "password";
    public static final String ENCODED_PASSWORD = "$2a$10$encodedPassword";

    // ── Domain ──

    // ── Workflow ──
    public static final String WORKFLOW_ID = "wf-001";
    public static final String NODE_ID = "node-001";
    public static final String GENERATION_ID = "gen-001";

    // ── DB ──
    public static final Long DB_CONNECTION_ID = 1L;
    public static final String DB_HOST = "localhost";
    public static final int DB_PORT = 5432;
    public static final String DB_NAME = "testdb";
    public static final String DB_USER = "dbuser";
    public static final String DB_PASSWORD = "dbpass";

    // ── LLM ──
    public static final String LLM_URL = "https://api.example.com";
    public static final String LLM_MODEL_NAME = "test-model";
    public static final String LLM_MODEL_TYPE = "gpt";
    public static final double LLM_TEMPERATURE = 0.0;
    public static final int LLM_MAX_TOKENS = 4096;

    // ── Engine ──
    public static final String ENGINE_URL = "http://localhost:8080";

    // ── Semantic ──
    public static final AgentType AGENT_TYPE_NL2SQL = AgentType.NL2SQL;

    // ── API Key ──
    public static final String API_KEY_VALUE = "uuid-api-key-value";
    public static final String API_KEY_NAME = "Test Key";

    // ── Security ──
    public static final String ACTING_USER_ID = "acting-user";
    public static final String JWT_TOKEN = "header.payload.signature";

    // ── Input / Query ──
    public static final String INPUT_QUESTION = "매출 현황을 보여줘";
    public static final String SQL_QUERY = "SELECT * FROM sales";
    public static final String SEMANTIC_DIALECT = "postgresql";
    public static final String DATABASE_DATE = "2024-01-01";
}
