package com.daquv.quvi.entity;

/**
 * SQL 을 어디로 보낼지 — 각 값의 실행 수단.
 *
 * <ul>
 *   <li>PROXY    : HTTP gateway({@code ProxyService}) 위임</li>
 *   <li>BIGQUERY : BigQuery SDK</li>
 *   <li>SALESFORCE : Salesforce REST API(SOQL)</li>
 *   <li>JDBC     : JdbcTemplate 직접 실행</li>
 * </ul>
 *
 * <p>이 값을 무엇으로 정하는지(두 축 collapse·우선순위)는 {@code DbSource#transport()}.
 *
 * <p>transport 는 <b>붙는 방법</b>이지 기능의 범위가 아니다 — SQL 글을 다루는 일(파싱·재작성·Access Rule·
 * Code Mapping)은 dialect 가 정하고 transport 를 보지 않는다. DB 를 건드리는 연산마다 이 transport 가 할 수
 * 있는지는 {@link #support} 한 곳에 적는다: 호출자는 "BigQuery 인가" 를 묻지 않고 연산을 묻는다.
 */
public enum DbTransport {
    JDBC, PROXY, BIGQUERY, SALESFORCE;

    /** DB 를 건드리는 연산 — 새 연산을 더하면 아래 switch 가 transport 마다 답을 요구한다. */
    public enum Operation {
        /** 결과를 한 번에 다 받지 않고 나눠 읽는다 — 큰 결과를 힙에 모으지 않는다. */
        STREAM,
        /** 실행 시간 상한을 transport 가 직접 건다. */
        STATEMENT_TIMEOUT,
        /** 도는 문장 하나를 밖에서 끊는다. */
        CANCEL,
        /** Schema 칸이 빈 연결에서 한정 없는 이름을 방언의 관례 기본 schema(PostgreSQL 의 public 등)로 한정한다. */
        DEFAULT_SCHEMA,
        /** Query Guard 의 측정 실행(야간 재검증·승격·튜닝, 운영자 1회 실측) — 캡으로 끊고 소요를 잰다. */
        MEASURED_EXECUTION,
        /** 직결 session 의 신원을 질문한 사람으로 바꾼다(Execute as subject). */
        SESSION_SUBJECT_SWITCH,
        /** 결과를 DB 가 알린 컬럼 타입과 함께 읽는다 — federation 이 그 타입으로 값을 잃지 않고 적재한다. */
        TYPED_FETCH,
        /** 사람이 승인한 읽기 전용이 아닌 문장들을 한 연결의 한 트랜잭션에서 돌려 commit·rollback 한다(Writes). */
        WRITE_TRANSACTION
    }

    /** {@code reason} 은 불가일 때 화면에 그대로 싣는 문장이다. */
    public record Support(boolean available, String reason) {
        static Support yes() {
            return new Support(true, null);
        }

        static Support no(String reason) {
            return new Support(false, reason);
        }
    }

    // default 를 두지 않는다 — transport 나 연산이 늘면 컴파일러가 빠진 칸을 짚는다. 빠진 칸이 조용히
    // "불가" 로 떨어지면 한 transport 가 그 기능에서 통째로 사라진다(#3417 이 그렇게 BigQuery 를 뺐다).
    public Support support(Operation op) {
        return switch (this) {
            case JDBC -> switch (op) {
                case STREAM, STATEMENT_TIMEOUT, CANCEL, DEFAULT_SCHEMA, MEASURED_EXECUTION,
                     SESSION_SUBJECT_SWITCH, TYPED_FETCH, WRITE_TRANSACTION -> Support.yes();
            };
            case BIGQUERY -> switch (op) {
                case STREAM, STATEMENT_TIMEOUT, CANCEL, DEFAULT_SCHEMA, MEASURED_EXECUTION, TYPED_FETCH ->
                        Support.yes();
                case SESSION_SUBJECT_SWITCH ->
                        Support.no("BigQuery 에서는 켤 수 없습니다 — session 신원을 바꾸는 문장이 없습니다.");
                case WRITE_TRANSACTION -> Support.no(
                        "BigQuery 에서는 쓰기를 켤 수 없습니다 — quvi 는 BigQuery SDK 로 쓰기 문장들을 한 트랜잭션에서 돌리지 않습니다.");
            };
            // 질의 한 번이 org 의 일일 API 한도를 쓰고, 도는 질의를 밖에서 끊는 API 가 없다 — 상한·취소·측정은 Salesforce 쪽이다.
            case SALESFORCE -> switch (op) {
                case STREAM, TYPED_FETCH -> Support.yes();
                case STATEMENT_TIMEOUT -> Support.no(
                        "Salesforce 는 질의마다 실행 상한을 걸 수 없습니다 — 상한은 Salesforce 가 정하고, quvi 는 응답을 기다리는 시간만 제한합니다.");
                // Bulk query job 은 abort 할 수 있지만 그것은 큰 federation 추출 하나의 길이다 — transport 의 답으로 올리면
                // REST 로 도는 질의도 끊긴다고 말하게 된다.
                case CANCEL -> Support.no(
                        "Salesforce 의 REST 질의는 끊는 API 가 없습니다 — 멈추면 quvi 가 남은 page 를 받지 않을 뿐이고, 큰"
                                + " federation 추출이 쓰는 Bulk query 만 abort 합니다.");
                case DEFAULT_SCHEMA -> Support.no("Salesforce 에는 schema 가 없습니다 — 객체 이름을 한정하지 않습니다.");
                case MEASURED_EXECUTION -> Support.no(
                        "Salesforce 는 실행을 캡에서 끊을 수 없어 Query Guard 의 측정 실행을 하지 않습니다.");
                case SESSION_SUBJECT_SWITCH -> Support.no(
                        "Salesforce 에서는 켤 수 없습니다 — 질의는 External Client App 에 정한 실행 사용자(Run As)로 돕니다.");
                case WRITE_TRANSACTION -> Support.no(
                        "Salesforce 에서는 쓰기를 켤 수 없습니다 — quvi 는 SOQL 질의만 보내고, 쓰기 문장을 트랜잭션으로 돌리지 않습니다.");
            };
            case PROXY -> switch (op) {
                case STREAM -> Support.no("gateway 가 결과를 통째로 돌려줍니다.");
                case STATEMENT_TIMEOUT, CANCEL -> Support.no("실행은 gateway 가 소유합니다 — 상한·취소도 gateway 쪽입니다.");
                case DEFAULT_SCHEMA -> Support.no(
                        "Schema 칸이 비면 이름을 schema 로 한정하지 않습니다 — 기본 schema 는 gateway 의 session 이 정합니다.");
                case MEASURED_EXECUTION ->
                        Support.no("위임(PROXY) 은 HTTP 왕복 시간을 느림의 근거로 쓸 수 있는지 아직 정하지 않았습니다.");
                case SESSION_SUBJECT_SWITCH ->
                        Support.no("위임(PROXY) DB Source 에서는 켤 수 없습니다 — 실행 주체로 좁히는 일은 gateway 가 이미 합니다.");
                case TYPED_FETCH ->
                        Support.no("gateway 가 결과의 컬럼 타입을 알리지 않아 값을 잃지 않고 적재할 수 없습니다.");
                // gateway 가 고객 쪽 계정과 규칙으로 실행하므로, 쓰기의 경계로 세울 계정을 quvi-data 가 이름 댈 수 없다.
                case WRITE_TRANSACTION -> Support.no(
                        "위임(PROXY) 연결은 gateway 가 고객 쪽 계정으로 실행해 쓰기를 열 수 없습니다.");
            };
        };
    }

    public boolean supports(Operation op) {
        return support(op).available();
    }
}
