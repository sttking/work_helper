package com.daquv.quviagent.store;

import com.daquv.quviagent.db.DialectDb;

/**
 * boundary — 대화·턴·항목·긴 글이 실제 DBMS 한 DB 에 있고 다른 인스턴스가 같은 순서로 읽는다. {@link SessionStoreTest} 의 시험을 그대로 실제 DBMS 에서
 * 돌린다(복제 없음).
 *
 * Rule: MDV-C5
 */
@DialectDb
class SessionStoreDialectIT extends SessionStoreTest {
}
