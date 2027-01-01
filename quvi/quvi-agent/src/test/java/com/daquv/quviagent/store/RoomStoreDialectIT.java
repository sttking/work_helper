package com.daquv.quviagent.store;

import com.daquv.quviagent.db.DialectDb;

/**
 * boundary — 사람의 방의 표와 질의가 실제 DBMS 에서도 같은 답을 낸다. {@link RoomStoreTest} 의 시험을 그대로 실제 DBMS 에서 돌린다.
 *
 * Rule: MSG-I1, MSG-I7, MSG-I9, CVL-I15
 */
@DialectDb
class RoomStoreDialectIT extends RoomStoreTest {

    // MySQL 의 TIMESTAMP 칸은 초까지만 둔다 — 같은 초에 공유한 답은 읽은 것과 가를 수 없다.
    @Override
    void later() throws InterruptedException {
        Thread.sleep(1_100);
    }
}
