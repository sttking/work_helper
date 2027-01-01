package com.daquv.quviagent.db;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.UUID;

/**
 * invariant — 접은 agent 체인은 접기 전 체인을 끝까지 적용한 것과 같은 스키마를 짓고, 접기 전 체인이 깔린 DB 는 그대로 넘어온다
 * ({@link ChangelogSquashContract}). 여기는 H2 — 실제 DBMS 는 {@link ChangelogSquashIT} 가 본다.
 */
class ChangelogSquashTest extends ChangelogSquashContract {

    @Override
    Connection freshDatabase() throws Exception {
        return DriverManager.getConnection("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
    }
}
