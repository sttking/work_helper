package com.daquv.quviagent.store;

import com.daquv.quviagent.db.DialectDb;

/**
 * incident — 기간이 지난 방의 말을 실제 DBMS 에서 지운다. {@link RoomRetentionTest} 의 시험을 그대로 실제 DBMS 에서 돌린다(복제 없음). 2026-12-26:
 * Oracle 에서는 첫 쪽의 조건이 빈 글(NULL)과 견주어져 아무것도 지워지지 않았다(#12545).
 */
@DialectDb
class RoomRetentionDialectIT extends RoomRetentionTest {
}
