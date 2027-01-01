package com.daquv.quviagent.askorder;

import com.daquv.quviagent.db.DialectDb;

/**
 * boundary — asks move on once and end with one answer on the real DBMS. Runs the tests of
 * {@link AsksTest} as they are.
 *
 * Rule: ASK-I6, ASK-I9
 */
@DialectDb
class AsksDialectIT extends AsksTest {
}
