package com.daquv.quviagent.relay;

import com.daquv.quviagent.db.DialectDb;

/**
 * boundary — 릴레이의 턴 토큰·감사가 실제 DBMS 에서 인스턴스 사이에 같다. {@link RelayDbStoreTest} 의 시험을 그대로 실제 DBMS 에서 돌린다(복제 없음).
 *
 * Rule: MDV-C5
 */
@DialectDb
class RelayDbStoreDialectIT extends RelayDbStoreTest {
}
