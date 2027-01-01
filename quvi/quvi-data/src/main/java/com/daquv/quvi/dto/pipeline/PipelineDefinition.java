package com.daquv.quvi.dto.pipeline;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pipeline 의 원천과 Stream 들 — text_store 에 JSON 으로 산다. 대상 DB Source·스키마·일정은 행의 칸이다. 이 모양이 그대로 저장
 * 카드에 보이고 그대로 실행된다: 실행이 채우는 것은 실행 변수({@code ${date:…}}·{@code ${cursor}})뿐이다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PipelineDefinition(
        HttpSource http,
        DbSourceRead db,
        List<Stream> streams) {

    public static final String SLICE_VALUE = "${value}";

    /** 값 조각의 이름 없는 변수의 이름 — {@code ${value}}. 이름 있는 것은 {@code value.이름}({@code ${value.이름}}). */
    public static final String VALUE_REF = "value";

    public List<Stream> streamsOrEmpty() {
        return streams == null ? List.of() : streams;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record HttpSource(
            String method,
            String url,
            Map<String, String> query,
            Map<String, String> headers,
            String body,
            KeyPlacement keyIn,
            String keyName,
            // 인증 키 앞에 붙이는 글(예: "Bearer ").
            String keyPrefix,
            // 응답 JSON 에서 레코드 배열까지의 점 경로. 비우면 응답 전체가 배열이거나 한 레코드다.
            String recordsPath,
            Paging paging,
            Integer minIntervalMs,
            // 창 단위 속도 제한 — windowSeconds 초 안에 windowCalls 번까지. 둘을 함께 적고, minIntervalMs 와 함께 걸 수 있다.
            Integer windowSeconds,
            Integer windowCalls,
            // 한 실행이 이 원천으로 내보내는 부름의 상한(다시 부르기 포함). 닿으면 실패가 아니라 BUDGET_STOPPED 로 끝난다.
            Integer callBudget,
            // 200 본문 안의 결과 코드를 읽는 규칙 — 위에서 아래로 처음 맞는 줄. 비우면 200 은 쪽이다.
            List<ResponseRule> responseRules,
            // 응답의 형식 — 비우면 JSON. CSV·XML 은 받은 자리에서 JSON 으로 바꿔 읽는다.
            RecordFormat format) {

        public HttpSource(String method, String url, Map<String, String> query, Map<String, String> headers, String body,
                          KeyPlacement keyIn, String keyName, String keyPrefix, String recordsPath, Paging paging,
                          Integer minIntervalMs) {
            this(method, url, query, headers, body, keyIn, keyName, keyPrefix, recordsPath, paging, minIntervalMs, null,
                    null, null, null, null);
        }

        public HttpSource(String method, String url, Map<String, String> query, Map<String, String> headers, String body,
                          KeyPlacement keyIn, String keyName, String keyPrefix, String recordsPath, Paging paging,
                          Integer minIntervalMs, List<ResponseRule> responseRules) {
            this(method, url, query, headers, body, keyIn, keyName, keyPrefix, recordsPath, paging, minIntervalMs, null,
                    null, null, responseRules, null);
        }

        public HttpSource(String method, String url, Map<String, String> query, Map<String, String> headers, String body,
                          KeyPlacement keyIn, String keyName, String keyPrefix, String recordsPath, Paging paging,
                          Integer minIntervalMs, Integer windowSeconds, Integer windowCalls, Integer callBudget) {
            this(method, url, query, headers, body, keyIn, keyName, keyPrefix, recordsPath, paging, minIntervalMs,
                    windowSeconds, windowCalls, callBudget, null, null);
        }

        public HttpSource(String method, String url, Map<String, String> query, Map<String, String> headers, String body,
                          KeyPlacement keyIn, String keyName, String keyPrefix, String recordsPath, Paging paging,
                          Integer minIntervalMs, RecordFormat format) {
            this(method, url, query, headers, body, keyIn, keyName, keyPrefix, recordsPath, paging, minIntervalMs, null,
                    null, null, null, format);
        }

        /** 부름 수 상한이 있는 원천인가 — 있으면 실행이 받은 조각을 남겨 다음 실행이 이어 받는다(DP-I28). */
        public boolean hasCallBudget() {
            return callBudget != null;
        }

        public List<ResponseRule> responseRulesOrEmpty() {
            return responseRules == null ? List.of() : responseRules;
        }
    }

    /**
     * 2xx 응답의 {@code path} 가 {@code values} 중 하나일 때 {@code action} 을 한다. {@code page} 가 있으면 그 쪽 위치에서만 맞는다.
     * {@code reason} 은 FAIL 의 실패 이유에 덧붙는다.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ResponseRule(String path, List<String> values, RulePage page, ResponseAction action, String reason) {

        public List<String> valuesOrEmpty() {
            return values == null ? List.of() : values;
        }
    }

    // RETRY: 일시 오류처럼 다시 부른다 / EMPTY: 이 호출(조각)에 레코드가 없다 — 첫 쪽에서만 / END: 쪽 넘김의 끝 / FAIL: 실행 실패.
    public enum ResponseAction {
        RETRY, EMPTY, END, FAIL
    }

    // FIRST: 이 호출의 첫 쪽 / LATER: 그 뒤의 쪽. 비우면 어느 쪽이든.
    public enum RulePage {
        FIRST, LATER
    }

    // PATH: url·Stream path 안의 ${key} 자리를 key 로 채운다 — keyName 은 쓰지 않는다.
    public enum KeyPlacement {
        NONE, QUERY, HEADER, PATH
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Paging(
            PagingKind kind,
            // PAGE: 쪽 번호 parameter / OFFSET: 건너뛸 수 parameter / CURSOR: 다음 cursor 를 싣는 parameter. RANGE 는 쓰지 않는다.
            String param,
            Integer start,
            String sizeParam,
            Integer size,
            // 응답의 전체 건수 경로 — 있으면 그만큼 받은 뒤 멈춘다.
            String totalPath,
            // CURSOR: 응답에서 다음 cursor 를 읽는 경로. 비었거나 없으면 끝이다.
            String cursorPath) {
    }

    // RANGE: url·Stream path 안의 ${page.start}·${page.end} 자리를 쪽의 첫·끝 레코드 위치(끝 포함)로 채운다.
    public enum PagingKind {
        NONE, PAGE, OFFSET, CURSOR, RANGE
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DbSourceRead(Long dbSourceId, String statement) {
    }

    /**
     * 원천이 주는 레코드 한 종류를 테이블 하나(와 자식 테이블)에 싣는 단위. {@code table} 이 Pipeline 안에서 Stream 을 가리키는
     * 이름이다 — 실행 기록·cursor·원본·Pipeline Object 가 이것으로 Stream 을 찾는다.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Stream(
            String table,
            SyncMode syncMode,
            // HTTP 원천: 원천의 주소 뒤에 붙는 경로와 이 Stream 만의 parameter·본문·레코드 경로·쪽 넘김. 비운 것은 원천의 것을 쓴다.
            StreamHttp http,
            // DB 원천: 이 Stream 의 읽기 전용 문장. 비우면 원천의 문장.
            String statement,
            List<Column> columns,
            List<String> keyColumns,
            String cursorColumn,
            // 대상이 비었고 cursor 도 없을 때의 ${cursor}.
            String cursorInitial,
            // full refresh append 가 실행 날짜를 싣는 DATE 칸 — columns 에 넣지 않는다. 비우면 run_date.
            String dateColumn,
            SchemaChangePolicy schemaChangePolicy,
            // 비운 한도는 0 이다 — 격리가 하나라도 있으면 Stream 이 실패한다.
            Integer quarantineMaxCount,
            Double quarantineMaxPercent,
            // 새 테이블이 바꿔 끼울 테이블보다 이 % 를 넘게 적으면 실패한다. 비우면 재지 않는다.
            Integer rowDropLimitPercent,
            List<Child> children,
            // 받기를 기간·key 범위·값 목록으로 나눠 나란히 받는다(DP-I21). 비우면 한 번에 받는다.
            Slicing slicing,
            // true 면 이미 있는 테이블(다른 적재 도구나 사람이 만든 것)을 이어받아 그 자리에서 싣는다 — 저장이 그 테이블을 Pipeline
            // Object 로 올린다. 비우면 QUVI 가 만든 테이블에만 싣는다.
            Boolean adoptTable,
            // 이 조건이 참인 레코드만 싣는다 — 레코드 경로를 읽는 SQL 꼴의 식(RecordExpression). 걸러진 수는 실행 기록에 남는다.
            String rowFilter,
            // true 면 원천의 빈 글(공백뿐인 것 포함)을 모든 칸과 식에서 NULL 로 읽는다.
            Boolean blankTextAsNull,
            // slicing 에 더해 나누는 조각들 — 조각마다 나눈 것을 모두 곱해 부른다(DP-I21). 비우면 slicing 하나다.
            List<Slicing> alsoSlicing,
            // FILE 원천: 이 Stream 이 읽는, 사람이 올린 파일.
            StreamFile file,
            // TABLE 원천: 이 Stream 의 값 표.
            ConstantTable constants,
            // 이 Stream 이 받은 레코드 전부에 차례로 거는 레코드 간 변환(DP-I31). 행 조건 뒤, 칸 앞에서 돈다.
            List<RecordStep> recordSteps) {

        public Stream(String table, SyncMode syncMode, StreamHttp http, String statement, List<Column> columns,
                      List<String> keyColumns, String cursorColumn, String cursorInitial, String dateColumn,
                      SchemaChangePolicy schemaChangePolicy, Integer quarantineMaxCount, Double quarantineMaxPercent,
                      Integer rowDropLimitPercent, List<Child> children, Slicing slicing, Boolean adoptTable,
                      String rowFilter, Boolean blankTextAsNull, List<Slicing> alsoSlicing, StreamFile file,
                      ConstantTable constants) {
            this(table, syncMode, http, statement, columns, keyColumns, cursorColumn, cursorInitial, dateColumn,
                    schemaChangePolicy, quarantineMaxCount, quarantineMaxPercent, rowDropLimitPercent, children, slicing,
                    adoptTable, rowFilter, blankTextAsNull, alsoSlicing, file, constants, null);
        }

        public Stream(String table, SyncMode syncMode, StreamHttp http, String statement, List<Column> columns,
                      List<String> keyColumns, String cursorColumn, String cursorInitial, String dateColumn,
                      SchemaChangePolicy schemaChangePolicy, Integer quarantineMaxCount, Double quarantineMaxPercent,
                      Integer rowDropLimitPercent, List<Child> children, Slicing slicing, Boolean adoptTable,
                      String rowFilter, Boolean blankTextAsNull) {
            this(table, syncMode, http, statement, columns, keyColumns, cursorColumn, cursorInitial, dateColumn,
                    schemaChangePolicy, quarantineMaxCount, quarantineMaxPercent, rowDropLimitPercent, children, slicing,
                    adoptTable, rowFilter, blankTextAsNull, null, null, null);
        }

        public Stream(String table, SyncMode syncMode, StreamHttp http, String statement, List<Column> columns,
                      List<String> keyColumns, String cursorColumn, String cursorInitial, String dateColumn,
                      SchemaChangePolicy schemaChangePolicy, Integer quarantineMaxCount, Double quarantineMaxPercent,
                      Integer rowDropLimitPercent, List<Child> children, Slicing slicing, Boolean adoptTable,
                      String rowFilter, Boolean blankTextAsNull, List<Slicing> alsoSlicing) {
            this(table, syncMode, http, statement, columns, keyColumns, cursorColumn, cursorInitial, dateColumn,
                    schemaChangePolicy, quarantineMaxCount, quarantineMaxPercent, rowDropLimitPercent, children, slicing,
                    adoptTable, rowFilter, blankTextAsNull, alsoSlicing, null, null);
        }

        public Stream(String table, SyncMode syncMode, StreamHttp http, String statement, List<Column> columns,
                      List<String> keyColumns, String cursorColumn, String cursorInitial, String dateColumn,
                      SchemaChangePolicy schemaChangePolicy, Integer quarantineMaxCount, Double quarantineMaxPercent,
                      Integer rowDropLimitPercent, List<Child> children, Slicing slicing, Boolean adoptTable,
                      String rowFilter, Boolean blankTextAsNull, StreamFile file, ConstantTable constants) {
            this(table, syncMode, http, statement, columns, keyColumns, cursorColumn, cursorInitial, dateColumn,
                    schemaChangePolicy, quarantineMaxCount, quarantineMaxPercent, rowDropLimitPercent, children, slicing,
                    adoptTable, rowFilter, blankTextAsNull, null, file, constants);
        }

        public Stream(String table, SyncMode syncMode, StreamHttp http, String statement, List<Column> columns,
                      List<String> keyColumns, String cursorColumn, String cursorInitial, String dateColumn,
                      SchemaChangePolicy schemaChangePolicy, Integer quarantineMaxCount, Double quarantineMaxPercent,
                      Integer rowDropLimitPercent, List<Child> children, Slicing slicing) {
            this(table, syncMode, http, statement, columns, keyColumns, cursorColumn, cursorInitial, dateColumn,
                    schemaChangePolicy, quarantineMaxCount, quarantineMaxPercent, rowDropLimitPercent, children, slicing,
                    null);
        }

        public Stream(String table, SyncMode syncMode, StreamHttp http, String statement, List<Column> columns,
                      List<String> keyColumns, String cursorColumn, String cursorInitial, String dateColumn,
                      SchemaChangePolicy schemaChangePolicy, Integer quarantineMaxCount, Double quarantineMaxPercent,
                      Integer rowDropLimitPercent, List<Child> children, Slicing slicing, Boolean adoptTable) {
            this(table, syncMode, http, statement, columns, keyColumns, cursorColumn, cursorInitial, dateColumn,
                    schemaChangePolicy, quarantineMaxCount, quarantineMaxPercent, rowDropLimitPercent, children, slicing,
                    adoptTable, null, null, null, null, null);
        }

        public Stream withFile(StreamFile newFile) {
            return new Stream(table, syncMode, http, statement, columns, keyColumns, cursorColumn, cursorInitial,
                    dateColumn, schemaChangePolicy, quarantineMaxCount, quarantineMaxPercent, rowDropLimitPercent,
                    children, slicing, adoptTable, rowFilter, blankTextAsNull, alsoSlicing, newFile, constants,
                    recordSteps);
        }

        public List<RecordStep> recordStepsOrEmpty() {
            return recordSteps == null ? List.of() : recordSteps;
        }

        /** 이 Stream 을 나누는 조각들 — {@code slicing} 이 처음이고 {@code alsoSlicing} 이 뒤다. 조각 종류가 빈 것은 뺀다. */
        public List<Slicing> slicings() {
            List<Slicing> out = new ArrayList<>();
            if (slicing != null && slicing.kind() != null) out.add(slicing);
            if (alsoSlicing != null) {
                for (Slicing s : alsoSlicing) {
                    if (s != null && s.kind() != null) out.add(s);
                }
            }
            return out;
        }

        /** 값을 다른 Stream 의 칸에서 읽는 조각들. */
        public List<Slicing> valueReads() {
            return slicings().stream().filter(Slicing::readsValues).toList();
        }

        public boolean readsBlankTextAsNull() {
            return Boolean.TRUE.equals(blankTextAsNull);
        }

        public boolean hasRowFilter() {
            return rowFilter != null && !rowFilter.isBlank();
        }

        public boolean adopts() {
            return Boolean.TRUE.equals(adoptTable);
        }

        public List<Column> columnsOrEmpty() {
            return columns == null ? List.of() : columns;
        }

        public List<String> keyColumnsOrEmpty() {
            return keyColumns == null ? List.of() : keyColumns;
        }

        public List<Child> childrenOrEmpty() {
            return children == null ? List.of() : children;
        }

        public SyncMode syncModeOrDefault() {
            return syncMode == null ? SyncMode.FULL_REFRESH_OVERWRITE : syncMode;
        }

        public SchemaChangePolicy policyOrStop() {
            return schemaChangePolicy == null ? SchemaChangePolicy.STOP : schemaChangePolicy;
        }

        public String dateColumnOrDefault() {
            return dateColumn == null || dateColumn.isBlank() ? "run_date" : dateColumn;
        }

        public boolean hasCursor() {
            return cursorColumn != null && !cursorColumn.isBlank();
        }
    }

    /**
     * 레코드 간 변환 한 단계(DP-I31). 종류마다 쓰는 칸이 다르고 나머지는 비운다: LATEST_PER_KEY·NUMBER_WITHIN_KEY·KEEP_KEYS_WHERE 는
     * {@code key}·{@code order}, NUMBER_WITHIN_KEY 는 더해 {@code name}, KEEP_KEYS_WHERE 는 더해 {@code condition}, GROUP 은
     * {@code group}·{@code aggregates}, JOIN 은 {@code other}·{@code join}·{@code condition}·{@code fields}, UNION 은
     * {@code other}. JOIN 의 조건과 식은 이 Stream 의 레코드를 {@code this.}, 다른 Stream 의 레코드를 {@code other.} 로 읽는다.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RecordStep(
            StepKind kind,
            List<String> key,
            List<OrderItem> order,
            String name,
            List<NamedExpression> group,
            List<StepAggregate> aggregates,
            String condition,
            String other,
            JoinKind join,
            List<NamedExpression> fields) {

        public List<String> keyOrEmpty() {
            return key == null ? List.of() : key;
        }

        public List<OrderItem> orderOrEmpty() {
            return order == null ? List.of() : order;
        }

        public List<NamedExpression> groupOrEmpty() {
            return group == null ? List.of() : group;
        }

        public List<StepAggregate> aggregatesOrEmpty() {
            return aggregates == null ? List.of() : aggregates;
        }

        public List<NamedExpression> fieldsOrEmpty() {
            return fields == null ? List.of() : fields;
        }

        public JoinKind joinOrInner() {
            return join == null ? JoinKind.INNER : join;
        }

        /** 이 단계가 다른 Stream 의 레코드를 읽는가. */
        public boolean readsOther() {
            return kind == StepKind.JOIN || kind == StepKind.UNION;
        }
    }

    public enum StepKind {
        LATEST_PER_KEY, NUMBER_WITHIN_KEY, GROUP, KEEP_KEYS_WHERE, JOIN, UNION
    }

    public enum JoinKind {
        INNER, LEFT
    }

    /** 순서의 한 항 — 식 하나와 방향. 방향을 비우면 오름차순이고 NULL 은 늘 맨 뒤다. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record OrderItem(String expression, Boolean descending) {

        public boolean isDescending() {
            return Boolean.TRUE.equals(descending);
        }
    }

    /** 이름 있는 식 — 단계가 레코드에 두는 field 의 이름과 값. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record NamedExpression(String name, String expression) {
    }

    /** GROUP 의 집계 — {@code expression} 을 비우면 COUNT 가 묶음의 레코드 수를 센다. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record StepAggregate(StepFunction function, String expression, String name) {
    }

    public enum StepFunction {
        COUNT, SUM, MIN, MAX, AVG
    }

    /**
     * 받기의 조각 — PERIOD 는 실행의 기간(${start:…}~${end:…})을 {@code days} 일씩, KEY_RANGE 는 {@code bounds} 의 이웃한 두 값
     * 사이(${keyFrom}~${keyTo}, 앞은 포함·뒤는 제외)씩, VALUES 는 값 하나(${value})씩 나눈다 — 값은 정의에 적거나
     * ({@code values}) 같은 Pipeline 의 다른 Stream 이 실은 칸에서 실행마다 읽는다({@code valuesFrom}), 둘 중 하나다.
     * {@code name} 은 적은 값 목록(또는 칸 하나)의 변수 이름이다 — 비우면 {@code ${value}}, 있으면 {@code ${value.이름}}. 조각 하나가
     * 실패하면 Stream 이 실패한다. 적은 값은 실행 날짜·기간의 변수({@code ${date:…}}·{@code ${start:…}}·{@code ${end:…}})를 품을 수
     * 있고, {@code firstWithRecords} 가 true 면 적은 차례로 하나씩 받아 레코드가 온 첫 값에서 멈춘다.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Slicing(SliceKind kind, Integer days, List<String> bounds, List<String> values, ValuesFrom valuesFrom,
                          String name, Boolean firstWithRecords) {

        public Slicing(SliceKind kind, Integer days, List<String> bounds, List<String> values, ValuesFrom valuesFrom,
                       String name) {
            this(kind, days, bounds, values, valuesFrom, name, null);
        }

        public Slicing(SliceKind kind, Integer days, List<String> bounds) {
            this(kind, days, bounds, null, null, null, null);
        }

        public Slicing(SliceKind kind, Integer days, List<String> bounds, List<String> values) {
            this(kind, days, bounds, values, null, null, null);
        }

        public Slicing(SliceKind kind, Integer days, List<String> bounds, List<String> values, ValuesFrom valuesFrom) {
            this(kind, days, bounds, values, valuesFrom, null, null);
        }

        public boolean stopsAtFirstWithRecords() {
            return Boolean.TRUE.equals(firstWithRecords);
        }

        /** 값을 다른 Stream 의 테이블에서 읽는 값 조각인가 — 그 Stream 이 끝난 뒤에 받는다(DP-I21). */
        public boolean readsValues() {
            return kind == SliceKind.VALUES && valuesFrom != null;
        }

        public List<String> boundsOrEmpty() {
            return bounds == null ? List.of() : bounds;
        }

        public List<String> valuesOrEmpty() {
            return values == null ? List.of() : values;
        }

        /** 적은 값 목록이나 칸 하나의 변수 — {@code value} 나 {@code value.이름}. */
        public String valueRef() {
            return name == null || name.isBlank() ? VALUE_REF : VALUE_REF + "." + name;
        }

        /**
         * 이 조각이 채우는 값 변수들 — 읽는 순서대로. 적은 값 목록은 하나, 칸에서 읽으면 읽는 칸마다(칸 하나면 {@link #valueRef},
         * 여럿이면 {@code value.칸}) 그리고 집계마다({@code value.집계이름}).
         */
        public List<String> valueRefs() {
            if (kind != SliceKind.VALUES) return List.of();
            if (valuesFrom == null) return List.of(valueRef());
            List<String> out = new ArrayList<>();
            boolean single = valuesFrom.column() != null && !valuesFrom.column().isBlank();
            for (String c : valuesFrom.groupColumns()) out.add(single ? valueRef() : VALUE_REF + "." + c);
            for (Aggregate a : valuesFrom.aggregatesOrEmpty()) out.add(VALUE_REF + "." + a.name());
            return out;
        }
    }

    /**
     * 값 조각의 값을 읽는 곳 — 같은 Pipeline 의 Stream(그 table 이름)과 그 Stream 이 그대로 싣는 칸. {@code column} 하나나
     * {@code columns} 여럿(고유한 쌍 — 서로 이어진 값이라 곱하지 않는다) 중 하나다. {@code aggregates} 는 그 칸들이 같은 행들의
     * 집계를 더한다. {@code filled} 의 칸이 모두 비지 않은 행만 읽는다.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ValuesFrom(String stream, String column, List<String> columns, List<Aggregate> aggregates,
                             List<String> filled) {

        public ValuesFrom(String stream, String column) {
            this(stream, column, null, null, null);
        }

        /** 값을 모으는 칸들 — {@code column} 이면 그 하나, 아니면 {@code columns}. */
        public List<String> groupColumns() {
            if (column != null && !column.isBlank()) return List.of(column);
            return columns == null ? List.of() : columns;
        }

        public List<Aggregate> aggregatesOrEmpty() {
            return aggregates == null ? List.of() : aggregates;
        }

        public List<String> filledOrEmpty() {
            return filled == null ? List.of() : filled;
        }

        /** 읽는 칸들과 집계가 읽는 칸들 — 모두 읽는 Stream 이 그대로 싣는 칸이어야 한다. */
        public List<String> allColumns() {
            List<String> out = new ArrayList<>(groupColumns());
            for (Aggregate a : aggregatesOrEmpty()) out.add(a.column());
            out.addAll(filledOrEmpty());
            return out;
        }
    }

    /** 값 조각이 읽는 행들의 집계 하나 — {@code name} 이 변수 이름({@code ${value.이름}})이다. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Aggregate(AggregateFunction function, String column, String name) {
    }

    public enum AggregateFunction {
        MIN, MAX
    }

    public enum SliceKind {
        PERIOD, KEY_RANGE, VALUES
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record StreamHttp(String path, Map<String, String> query, String body, String recordsPath, Paging paging,
                             // 적으면 원천의 규칙 대신 이 목록을 쓴다 — 빈 목록은 규칙 없음이다.
                             List<ResponseRule> responseRules,
                             RecordFormat format) {

        public StreamHttp(String path, Map<String, String> query, String body, String recordsPath, Paging paging) {
            this(path, query, body, recordsPath, paging, null, null);
        }

        public StreamHttp(String path, Map<String, String> query, String body, String recordsPath, Paging paging,
                          List<ResponseRule> responseRules) {
            this(path, query, body, recordsPath, paging, responseRules, null);
        }
    }

    /**
     * 받은 바이트를 레코드로 읽는 방법. CSV 의 구분자·머리줄, 글자 집합(UTF-8 로 읽을 수 없으면 {@code fallbackCharset}),
     * 압축(ZIP 안의 한 파일·gzip)을 정한다. 올린 파일은 올릴 때 압축을 풀고 글자 집합을 읽어 글로 두므로 거기에는 형식만 쓴다.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RecordFormat(
            FormatKind kind,
            // CSV: 한 글자. 비우면 쉼표. 탭은 "\t".
            String delimiter,
            // CSV: 첫 줄이 칸 이름인가. 비우면 true. false 면 칸 이름은 c1, c2, …
            Boolean header,
            // 비우면 UTF-8.
            String charset,
            String fallbackCharset,
            ArchiveKind archive,
            // ZIP 안에서 읽을 파일 이름. 비우면 파일이 하나뿐인 ZIP 만 읽는다.
            String archiveEntry) {

        public FormatKind kindOrJson() {
            return kind == null ? FormatKind.JSON : kind;
        }

        public ArchiveKind archiveOrNone() {
            return archive == null ? ArchiveKind.NONE : archive;
        }

        public boolean headerOrTrue() {
            return header == null || header;
        }

        /** 받은 바이트를 그대로 JSON 글로 읽는 형식인가 — 바꿀 것도 풀 것도 없다. */
        public boolean plainJson() {
            return kindOrJson() == FormatKind.JSON && archiveOrNone() == ArchiveKind.NONE
                    && (charset == null || charset.isBlank()) && (fallbackCharset == null || fallbackCharset.isBlank());
        }
    }

    public enum FormatKind {
        JSON, CSV, XML
    }

    public enum ArchiveKind {
        NONE, ZIP, GZIP
    }

    /** 사람이 올린 파일 하나 — 원천이 FILE 인 Stream 이 읽는다. 이름·크기·sha256 은 저장이 올린 파일에서 채운다. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record StreamFile(String fileId, String name, Long bytes, String sha256, RecordFormat format,
                             // XML: 레코드가 되는 원소의 경로(뿌리 원소 이름부터, 점으로 잇는다).
                             String recordsPath) {
    }

    /** 정의 안에 적는 값 표 — 값은 모두 글이고 칸 type 으로 바꾸는 것은 다른 원천과 같다. null 은 빈 값이다. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ConstantTable(List<String> columns, List<List<String>> rows) {

        public List<String> columnsOrEmpty() {
            return columns == null ? List.of() : columns;
        }

        public List<List<String>> rowsOrEmpty() {
            return rows == null ? List.of() : rows;
        }
    }

    /**
     * 부모 레코드(또는 부모 원소) 하나에서 여러 행을 만드는 자식 테이블 — 배열({@code path}), 칸 여러 개({@code unpivot}), 글 하나
     * ({@code explode}) 중 하나로 만든다. 칸은 배열이면 그 원소를, unpivot·explode 면 부모 레코드를 읽고 만든 행마다의 값을
     * {@code _name}·{@code _value}·{@code _piece}·{@code _index} 로 읽는다. {@code rowFilter} 가 참인 행만 싣고, {@code distinct}
     * 면 한 부모 안에서 칸 값이 같은 행은 처음 것만 싣는다.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Child(String path, String table, List<Column> columns, List<Child> children, List<UnpivotItem> unpivot,
                        Explode explode, String rowFilter, Boolean distinct) {

        public Child(String path, String table, List<Column> columns, List<Child> children) {
            this(path, table, columns, children, null, null, null, null);
        }

        public List<Column> columnsOrEmpty() {
            return columns == null ? List.of() : columns;
        }

        public List<Child> childrenOrEmpty() {
            return children == null ? List.of() : children;
        }

        public List<UnpivotItem> unpivotOrEmpty() {
            return unpivot == null ? List.of() : unpivot;
        }

        /** 부모의 칸·글에서 행을 만드는가 — 아니면 배열의 원소마다 한 행이다. */
        public boolean fansOut() {
            return !unpivotOrEmpty().isEmpty() || explode != null;
        }

        public boolean hasRowFilter() {
            return rowFilter != null && !rowFilter.isBlank();
        }

        public boolean distinctRows() {
            return Boolean.TRUE.equals(distinct);
        }
    }

    /** unpivot 의 칸 하나 — {@code name} 이 그 행의 {@code _name}, {@code path} 가 읽는 부모의 경로(그 값이 {@code _value})다. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record UnpivotItem(String name, String path) {
    }

    /** 부모의 글 {@code path} 를 {@code separator} 로 쪼갠다 — 조각마다 앞뒤 공백을 떼고, 빈 조각은 버린다. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Explode(String path, String separator) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Column(
            String name,
            NeutralType type,
            // TEXT 의 글자 수.
            Integer length,
            Integer precision,
            Integer scale,
            // HTTP: 레코드 안의 점 경로 / DB: 결과 칸 이름. 비우면 name. ${value} 면 그 레코드를 받은 값 조각의 값이다.
            String path,
            // DATE·TIMESTAMP 를 글에서 읽는 형식(java.time 패턴). 비우면 ISO 와 yyyyMMdd.
            String format,
            ColumnHandling handling,
            // ENCRYPTED: gateway 가 그대로 받는 Encryption Key Name 과, 암호화를 맡는 PROXY DB Source.
            String encryptionKeyName,
            Long gatewayDbSourceId,
            // path 대신 값을 만드는 SQL 꼴의 식(RecordExpression) — 같은 레코드의 경로를 읽는다. path 와 함께 두지 않는다.
            String expression,
            // DECIMAL: 소수 자릿수가 scale 을 넘는 값을 어떻게 하는가(DP-I26). 비우면 격리다.
            NumberOverflow overflow,
            // ROUND_OR_NULL: 절댓값이 이 값 이상이면 반올림하고 그보다 작으면 NULL 로 싣는다.
            BigDecimal overflowFloor) {

        public Column(String name, NeutralType type, Integer length, Integer precision, Integer scale, String path,
                      String format, ColumnHandling handling, String encryptionKeyName, Long gatewayDbSourceId,
                      String expression) {
            this(name, type, length, precision, scale, path, format, handling, encryptionKeyName, gatewayDbSourceId,
                    expression, null, null);
        }

        public Column(String name, NeutralType type, Integer length, Integer precision, Integer scale, String path,
                      String format, ColumnHandling handling, String encryptionKeyName, Long gatewayDbSourceId) {
            this(name, type, length, precision, scale, path, format, handling, encryptionKeyName, gatewayDbSourceId,
                    null);
        }

        public static Column of(String name, NeutralType type, Integer length, Integer precision, Integer scale,
                                String path, String format) {
            return new Column(name, type, length, precision, scale, path, format, null, null, null);
        }

        public boolean computed() {
            return expression != null && !expression.isBlank();
        }

        public String pathOrName() {
            return path == null || path.isBlank() ? name : path;
        }

        public boolean carriesSliceValue() {
            return sliceValueRef() != null;
        }

        /** 칸이 싣는 값 변수 — {@code value} 나 {@code value.이름}. 값 조각의 값을 싣지 않으면 null. */
        public String sliceValueRef() {
            if (path == null || !path.startsWith("${value") || !path.endsWith("}")) return null;
            String ref = path.substring(2, path.length() - 1);
            return ref.equals(VALUE_REF) || ref.matches("value\\.[A-Za-z_][A-Za-z0-9_]*")
                    ? ref.toLowerCase(Locale.ROOT) : null;
        }

        public ColumnHandling handlingOrLoad() {
            return handling == null ? ColumnHandling.LOAD : handling;
        }

        public Column withType(NeutralType t, Integer len, Integer p, Integer s) {
            return new Column(name, t, len, p, s, path, format, handling, encryptionKeyName, gatewayDbSourceId,
                    expression, overflow, overflowFloor);
        }

        public NumberOverflow overflowOrQuarantine() {
            return overflow == null ? NumberOverflow.QUARANTINE : overflow;
        }
    }

    public enum NeutralType {
        TEXT, INTEGER, BIGINT, DECIMAL, DOUBLE, BOOLEAN, DATE, TIMESTAMP
    }

    public enum NumberOverflow {
        QUARANTINE, ROUND, ROUND_OR_NULL
    }

    public enum ColumnHandling {
        LOAD, NOT_LOADED, ENCRYPTED
    }

    public enum SchemaChangePolicy {
        STOP, WIDEN
    }
}
