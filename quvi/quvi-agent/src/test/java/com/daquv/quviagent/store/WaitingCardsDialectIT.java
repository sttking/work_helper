package com.daquv.quviagent.store;

import com.daquv.quviagent.db.DialectDb;

/**
 * boundary — 기다리는 카드를 읽는 질의와 그 순서가 실제 DBMS 에서도 같다. {@link WaitingCardsTest} 의 시험을 그대로 실제 DBMS 에서 돌린다(복제 없음).
 *
 * Rule: SBS-C7, SBS-C15
 */
@DialectDb
class WaitingCardsDialectIT extends WaitingCardsTest {
}
