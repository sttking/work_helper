package com.daquv.quvi.service.sl;

import com.daquv.quvi.BaseUniverseIntegrationTest;

/** SL 통합 테스트 — Universe 배선은 {@link BaseUniverseIntegrationTest} 가 갖는다. */
public abstract class BaseSlIntegrationTest extends BaseUniverseIntegrationTest {

    /** diff 가 그 소스의 semantic table 에 짓는 선택 키 — 소스 없는 키는 아무 항목도 고르지 않는다. */
    protected String tableKey(Integer dbConnectionId, String tableName) {
        return "table:" + universeSourceIdFor(dbConnectionId) + ":" + tableName;
    }
}
