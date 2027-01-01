package com.daquv.quviagent.store;

import com.daquv.quviagent.db.DialectDb;

/**
 * boundary — 항목의 보이는 범위(요청자만/대화 전체)가 실제 DBMS 에서 인스턴스 사이에 같다. {@link EntryVisibilityStoreTest} 의 시험을 그대로 실제 DBMS 에서
 * 돌린다(복제 없음).
 *
 * Rule: MDV-C5
 */
@DialectDb
class EntryVisibilityStoreDialectIT extends EntryVisibilityStoreTest {
}
