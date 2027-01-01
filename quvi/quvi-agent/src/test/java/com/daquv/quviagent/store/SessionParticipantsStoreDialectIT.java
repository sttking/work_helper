package com.daquv.quviagent.store;

import com.daquv.quviagent.db.DialectDb;

/**
 * boundary — 참가자·참가자의 말이 실제 DBMS 에서 인스턴스 사이에 곧바로 보인다. {@link SessionParticipantsStoreTest} 의 시험을 그대로 실제 DBMS 에서
 * 돌린다(복제 없음).
 *
 * Rule: MDV-C5
 */
@DialectDb
class SessionParticipantsStoreDialectIT extends SessionParticipantsStoreTest {
}
