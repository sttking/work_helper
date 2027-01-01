package com.daquv.quviagent.coordination;

import com.daquv.quviagent.db.DialectDb;

/**
 * boundary — 인스턴스 협조 표(등록·Lease·신호·쓸기)가 실제 DBMS 에서 한 소유자만 쥔다. {@link CoordinationTest} 의 시험을 그대로 실제 DBMS 에서 돌린다(복제
 * 없음).
 *
 * Rule: MDV-C5
 */
@DialectDb
class CoordinationDialectIT extends CoordinationTest {
}
