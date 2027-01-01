package com.daquv.quviagent.store;

import com.daquv.quviagent.db.DialectDb;

/**
 * boundary — 확인할 메시지를 세는 질의가 실제 DBMS 에서도 같은 줄을 낸다. {@link ToCheckTest} 의 시험을 그대로 실제 DBMS 에서 돌린다(복제 없음).
 *
 * Rule: CVL-I15
 */
@DialectDb
class ToCheckDialectIT extends ToCheckTest {

    // MySQL 의 TIMESTAMP 칸은 초까지만 둔다 — 같은 초에 온 말은 읽은 것과 가를 수 없다.
    @Override
    void later() throws InterruptedException {
        Thread.sleep(1_100);
    }
}
