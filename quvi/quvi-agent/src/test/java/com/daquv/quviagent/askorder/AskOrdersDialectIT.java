package com.daquv.quviagent.askorder;

import com.daquv.quviagent.db.DialectDb;

/**
 * boundary — Ask Orders are written, read back and guarded against a second change on the real DBMS. Runs the tests of
 * {@link AskOrdersTest} as they are.
 *
 * Rule: ASK-I4
 */
@DialectDb
class AskOrdersDialectIT extends AskOrdersTest {
}
