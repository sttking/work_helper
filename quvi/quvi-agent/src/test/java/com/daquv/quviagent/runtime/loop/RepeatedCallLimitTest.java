package com.daquv.quviagent.runtime.loop;

import java.util.ArrayList;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.runtime.tool.ToolResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 모든 agent 루프가 같은 규칙으로 같은 호출의 되풀이를 막는다: 같은 tool 을 같은 인자로 불러 같은 결과를
 * 받은 횟수를 (tool, 인자) 마다 세고, 상한 한 칸 앞에 닿으면 그 열쇠의 다음 호출을 거절하며, 거절된 열쇠를 또 부르면 멈춘다.
 * 인자가 다르면 다른 일이고, 같은 인자에 결과가 바뀌면 처음부터 센다. 사이에 다른 호출이 끼어도 이어 세고, 한 응답 안의 같은
 * 호출은 한 번 센다. 진입 전에 쌓인 호출은 세지 않는다. 호출마다 달리 찍히는 id 는 같은 결과로 보되 숫자는 가리지 않는다.
 * quvi-data 의 같은 이름 시험을 옮긴 것이다 — 장부만 quvi-data 의 agent state 대신 {@link LoopEntry} 다.
 * (CLAUDE.md `Testing > Test purpose` — invariant)
 *
 * Rule: PL-I10b
 */
class RepeatedCallLimitTest {

    private static final int CAP = 3;
    private static final String OK = ToolResponse.success("rows");
    // quvi-data 의 data surface 가 쓰는 오류 code — 이 agent 는 MCP 서버가 준 봉투를 그대로 모델에게 넘긴다.
    private static final String SQL_EXECUTION_ERROR = "SQL_EXECUTION_ERROR";
    private static final String NOT_PERMITTED = "NOT_PERMITTED";
    private static final String DATA_SURFACE_ERROR = "DATA_SURFACE_ERROR";
    private static final String NOT_FOUND = ToolResponse.error(SQL_EXECUTION_ERROR, "column x not found");

    private final LoopEntry state = new LoopEntry(new ArrayList<>());

    private RepeatedCallLimit limit() {
        return new RepeatedCallLimit(CAP, LoopGuard.OFF, state);
    }

    private void call(String tool, String args, String response) {
        state.addToolHistory(callJson(tool, args), response);
    }

    private static String callJson(String tool, String args) {
        return "{\"tool\":\"" + tool + "\",\"arguments\":" + args + "}";
    }

    private boolean blocked(RepeatedCallLimit limit, String tool, String args) {
        return limit.refusal(tool, RepeatedCallLimit.keyOfCall(callJson(tool, args))) != null;
    }

    @Test
    void sameResultForSameArguments_blocksTheNextCallOneBeforeTheCap() {
        RepeatedCallLimit limit = limit();

        call("ListTables", "{\"q\":\"a\"}", OK);
        assertThat(limit.observe(state)).isEmpty();
        assertThat(blocked(limit, "ListTables", "{\"q\":\"a\"}")).isFalse();
        call("ListTables", "{\"q\":\"a\"}", OK);
        assertThat(limit.observe(state)).isEmpty();

        assertThat(blocked(limit, "ListTables", "{\"q\":\"a\"}")).isTrue();
        assertThat(blocked(limit, "ListTables", "{\"q\":\"b\"}")).isFalse();
    }

    @Test
    void refusalOfARepeatedError_quotesTheErrorCutAtTwoHundredCharsAndNamesTheArgumentsNotTheirValues() {
        RepeatedCallLimit limit = limit();
        String args = "{\"sql\":\"select secret from t\",\"limit\":5}";
        String longError = ToolResponse.error(SQL_EXECUTION_ERROR, "x".repeat(300));

        call("ExecuteSql", args, longError);
        limit.observe(state);
        call("ExecuteSql", args, longError);
        limit.observe(state);

        String refusal = limit.refusal("ExecuteSql", RepeatedCallLimit.keyOfCall(callJson("ExecuteSql", args)));
        assertThat(refusal).contains("ERROR: not run. ExecuteSql with these arguments (sql, limit) returned the same "
                + "error 2 times — SQL_EXECUTION_ERROR: " + "x".repeat(200) + "…")
                .doesNotContain("x".repeat(201))
                .doesNotContain("select secret");
    }

    @Test
    void refusalOfARepeatedSuccess_sendsTheModelBackToTheResultItAlreadyHas() {
        RepeatedCallLimit limit = limit();

        call("ListTables", "{}", OK);
        limit.observe(state);
        call("ListTables", "{}", OK);
        limit.observe(state);

        assertThat(limit.refusal("ListTables", RepeatedCallLimit.keyOfCall(callJson("ListTables", "{}"))))
                .contains("ERROR: not run. ListTables with these arguments returned the same result 2 times. "
                        + "Use the result you already have, or change the arguments.");
    }

    @Test
    void argumentKeyOrder_doesNotMakeADifferentCall() {
        RepeatedCallLimit limit = limit();

        call("GetLog", "{\"sourceName\":\"quvi\",\"command\":\"tail\"}", OK);
        limit.observe(state);
        call("GetLog", "{\"command\":\"tail\",\"sourceName\":\"quvi\"}", OK);
        limit.observe(state);

        assertThat(blocked(limit, "GetLog", "{\"sourceName\":\"quvi\",\"command\":\"tail\"}")).isTrue();
    }

    @Test
    void differentArgumentsWithTheSameError_areNeverCounted() {
        RepeatedCallLimit limit = limit();

        for (int i = 0; i < 5; i++) {
            call("ExecuteSql", "{\"sql\":\"select " + i + "\"}", NOT_FOUND);
            assertThat(limit.observe(state)).isEmpty();
        }

        assertThat(blocked(limit, "ExecuteSql", "{\"sql\":\"select 4\"}")).isFalse();
    }

    @Test
    void sameArgumentsWhoseResultChanges_restartTheCount() {
        RepeatedCallLimit limit = limit();

        call("ReadEval", "{}", ToolResponse.success("passed 3"));
        limit.observe(state);
        call("ReadEval", "{}", ToolResponse.success("passed 5"));
        limit.observe(state);
        call("ReadEval", "{}", ToolResponse.success("passed 6"));
        limit.observe(state);

        assertThat(blocked(limit, "ReadEval", "{}")).isFalse();
    }

    @Test
    void otherCallsInBetween_doNotResetTheCount() {
        RepeatedCallLimit limit = limit();

        call("GetContext", "{\"name\":\"a\"}", OK);
        limit.observe(state);
        call("GetContext", "{\"name\":\"b\"}", NOT_FOUND);
        limit.observe(state);
        call("GetContext", "{\"name\":\"a\"}", OK);
        limit.observe(state);

        assertThat(blocked(limit, "GetContext", "{\"name\":\"a\"}")).isTrue();
    }

    @Test
    void identicalCallsInOneResponse_countOnce() {
        RepeatedCallLimit limit = limit();

        call("ListTables", "{}", OK);
        call("ListTables", "{}", OK);
        limit.observe(state);

        assertThat(blocked(limit, "ListTables", "{}")).isFalse();
    }

    @Test
    void callingARefusedKeyAgain_stops() {
        RepeatedCallLimit limit = limit();
        String key = RepeatedCallLimit.keyOfCall(callJson("ListTables", "{}"));
        call("ListTables", "{}", OK);
        limit.observe(state);
        call("ListTables", "{}", OK);
        limit.observe(state);

        String refusal = limit.refusal("ListTables", key);
        state.addUnexecutedToolCall("ListTables", refusal, key);
        assertThat(limit.observe(state)).isEmpty();
        state.addUnexecutedToolCall("ListTables", refusal, key);

        assertThat(limit.observe(state)).map(RepeatedCallLimit.Trip::tool).contains("ListTables");
    }

    @Test
    void callsNeverRun_areKeyedByTheErrorNotTheArguments() {
        RepeatedCallLimit limit = limit();
        String unavailable = ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "Tool 'EditEval' is deferred");

        state.addUnexecutedToolCall("EditEval", unavailable);
        limit.observe(state);
        state.addUnexecutedToolCall("EditEval", unavailable);
        limit.observe(state);

        assertThat(limit.refusal("EditEval", RepeatedCallLimit.keyOfUnexecuted("EditEval", unavailable))).isNotNull();
    }

    @Test
    void policyRefusalsWithDifferentArguments_areDifferentCalls_evenWhenTheRefusalIsTheSame() {
        RepeatedCallLimit limit = limit();
        String rejected = ToolResponse.error(NOT_PERMITTED, "Access Rule could not be applied");

        for (String sql : new String[]{"a", "b", "c", "d", "e"}) {
            String args = "{\"sql\":\"" + sql + "\"}";
            state.addPolicyRefusedToolCall("ExecuteSql", callJson("ExecuteSql", args), rejected);
            assertThat(limit.observe(state)).isEmpty();
            assertThat(blocked(limit, "ExecuteSql", args)).isFalse();
        }
    }

    @Test
    void policyRefusalWithTheSameArguments_isRefusedByItsArguments() {
        RepeatedCallLimit limit = limit();
        String rejected = ToolResponse.error(NOT_PERMITTED, "Access Rule could not be applied");
        String args = "{\"sql\":\"select 1\"}";

        state.addPolicyRefusedToolCall("ExecuteSql", callJson("ExecuteSql", args), rejected);
        limit.observe(state);
        state.addPolicyRefusedToolCall("ExecuteSql", callJson("ExecuteSql", args), rejected);
        limit.observe(state);

        assertThat(limit.refusal("ExecuteSql", RepeatedCallLimit.keyOfCall(callJson("ExecuteSql", args))))
                .contains("ExecuteSql with these arguments (sql) returned the same error 2 times");
        assertThat(blocked(limit, "ExecuteSql", "{\"sql\":\"select 2\"}")).isFalse();
    }

    @Test
    void missingRequiredArgument_isKeyedByTheError_andTheNextOneIsTakenAsTheRefusal() {
        RepeatedCallLimit limit = limit();
        String missing = ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "expr is required");

        call("addExpression", "{\"name\":\"a\"}", missing);
        assertThat(limit.observe(state)).isEmpty();
        call("addExpression", "{\"name\":\"b\"}", missing);
        assertThat(limit.observe(state)).isEmpty();
        call("addExpression", "{\"name\":\"c\"}", missing);
        assertThat(limit.observe(state)).isEmpty();
        call("addExpression", "{\"name\":\"d\"}", missing);

        assertThat(limit.observe(state)).map(RepeatedCallLimit.Trip::tool).contains("addExpression");
    }

    @Test
    void missingRequiredArgumentWrappedInADataSurfaceError_isKeyedByTheErrorToo() {
        RepeatedCallLimit limit = limit();
        String missing = ToolResponse.error(DATA_SURFACE_ERROR,
                ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "tableName is required"));

        call("GetTableSchema", "{\"schema\":\"a\"}", missing);
        assertThat(limit.observe(state)).isEmpty();
        call("GetTableSchema", "{\"schema\":\"b\"}", missing);
        assertThat(limit.observe(state)).isEmpty();
        call("GetTableSchema", "{\"schema\":\"c\"}", missing);
        assertThat(limit.observe(state)).isEmpty();
        call("GetTableSchema", "{\"schema\":\"d\"}", missing);

        assertThat(limit.observe(state)).map(RepeatedCallLimit.Trip::tool).contains("GetTableSchema");
    }

    @Test
    void invalidArgument_isKeyedByTheArguments_becauseItAlsoReportsLookupsThatFoundNothing() {
        RepeatedCallLimit limit = limit();
        String notFound = ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Join not found");

        for (int i = 0; i < 5; i++) {
            call("JoinEdit", "{\"name\":\"j" + i + "\"}", notFound);
            assertThat(limit.observe(state)).isEmpty();
        }
    }

    @Test
    void historyBeforeTheEntry_isNotCounted() {
        call("ListTables", "{}", OK);
        call("ListTables", "{}", OK);
        RepeatedCallLimit limit = limit();

        call("ListTables", "{}", OK);
        limit.observe(state);

        assertThat(blocked(limit, "ListTables", "{}")).isFalse();
    }

    @Test
    void idsThatDifferPerCall_areTheSameResult_butNumbersAreNot() {
        assertThat(RepeatedCallLimit.normalize("job 3f2a9c1e-0b7d-4e21-9a55-1c2d3e4f5a6b at 2026-10-29T14:01:00Z"))
                .isEqualTo(RepeatedCallLimit.normalize("job 7c1e2d3f-4a5b-4c6d-8e9f-0a1b2c3d4e5f at 2026-10-29T14:02:31Z"));
        assertThat(RepeatedCallLimit.normalize("{\"rowCount\":12345678}"))
                .isNotEqualTo(RepeatedCallLimit.normalize("{\"rowCount\":12345679}"));
    }

    @Test
    void sameSqlOverSeveralPages_isCountedAsTheSameResultAlthoughEveryAttemptCarriesItsOwnResultIndex() {
        RepeatedCallLimit limit = limit();
        String args = "{\"sql\":\"select a from t\"}";

        call("ExecuteSql", args, ToolResponse.success("{\"rows\":[[1]],\"nextOffset\":1,\"resultIndex\":0}"));
        assertThat(limit.observe(state)).isEmpty();
        call("ExecuteSql", args, ToolResponse.success("{\"rows\":[[1]],\"nextOffset\":1,\"resultIndex\":1}"));
        assertThat(limit.observe(state)).isEmpty();

        assertThat(blocked(limit, "ExecuteSql", args)).isTrue();
        call("ExecuteSql", args, ToolResponse.success("{\"rows\":[[1]],\"nextOffset\":1,\"resultIndex\":2}"));
        assertThat(limit.observe(state)).isPresent();
    }
}
