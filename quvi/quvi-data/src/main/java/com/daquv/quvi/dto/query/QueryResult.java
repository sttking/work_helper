package com.daquv.quvi.dto.query;

import java.util.List;
import com.fasterxml.jackson.annotation.JsonAlias;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * ExecuteSql 시도 하나 — 응답 SQL 목록의 항목 하나가 된다. 실패한 시도도 이것 하나를 남긴다
 * ({@code errorCode} 가 채워진다).
 */
// 재개 checkpoint 에 실린 항목은 그 turn 이 끝날 때까지 다시 읽힌다 — 이 class 에서 걷어낸 칸이 남은 옛 checkpoint 도
// 읽혀야 한다(모르는 칸에서 터지면 그 대기 turn 은 재개되지 못한다).
@JsonIgnoreProperties({"tablePipe", "columnTotals", "computation", "validated", "sampleTailCount", "rowsWindowed",
        "selectAliasTrace", "valueInterpretations"})
@Data
@NoArgsConstructor
public class QueryResult {
    private String sqlQuery;
    private List<ColumnMetadata> columnMetadata;

    // SQL 실행 결과 캐리어 (header + positional row-array).
    private SqlResult result;

    // 실행/검증 오류 — code 는 agent 에게 돌려준 도구 응답의 code 그대로다. null 이면 성공한 시도.
    private String errorCode;
    private String errorMessage;

    // 이 SQL 의 절별 분해 (clause_breakdown — 표시 전용 파생).
    // null 허용: 분해 실패/부재가 실행·결과에 영향을 주면 안 된다 (non-fatal 등급).
    private JsonNode queryBreakdown;

    // 같은 분석의 구조 신호 — Statistics 의 질의 유형만 읽는다. 응답에는 싣지 않는다.
    @JsonIgnore
    private Map<String, Boolean> sqlFeatures;

    // 분석 근거 (표시 전용 파생, AnalysisEvidence) — 응답 직전에 붙는다. null 허용: 실패가 응답을 막지 않는다.
    private JsonNode evidence;

    // 적용된 권한 (AccessDisclosure) — 이 SQL 에 실제로 들어간 Access Rule 의 사용자용 사본. 비면 셰이핑 없음.
    private List<Map<String, Object>> accessRules;

    // agent 가 작성한 원문 SQL. sqlQuery 는 실행문(SL 전개·RLS 적용 후)이라 둘은 다르다.
    // 같은 객체에 담는 이유: ExecuteSql 이 여러 번 호출돼도 "어느 실행의 원문인지" 가 자동으로 맞는다.
    private String authoredSql;

    // authoredSql 이 짚은 semantic table 과 semantic table 별 column (1차 분석 references — 치환 전 agent 어휘). 분석 근거의 "사용".
    // 분석하지 못한 문장이면 null 이다 — "아무것도 안 짚었다" 와 섞지 않는다.
    private List<String> referencedTables;
    private Map<String, List<String>> referencedColumns;

    // authoredSql → sqlQuery 사이에 일어난 치환·주입 (표시 전용, 판정 무관).
    // 이게 있으면 원문만 보여주고도 실행문을 되돌릴 수 있어 실행문을 보관하지 않는다.
    private List<ExecutionRewrite> rewrites;

    // 셰이핑 *전* 실행문 — SL 전개·Code Mapping 까지는 끝났고 RLS 만 안 걸린 상태.
    // 나중에 다시 실행하려고 보관하는 SQL 은 이 형태여야 한다: sqlQuery(셰이핑본)를
    // 보관하면 저작 시점 Access Rule 이 얼어붙고, authoredSql 은 SL 어휘라 그대로는 실행되지 않는다.
    private String unshapedSql;

    // 변형이 본문을 내기 전에 끊긴 실패 — sqlQuery·unshapedSql 은 agent 원문일 뿐이다. 그대로 두는 까닭은 시도 기록과
    // Trace 가 원문으로 항목을 짝짓기 때문이고, 응답 항목만 두 칸을 비운다: 실행 없는 설정의 호출자는 실행문 칸을 돌린다.
    private boolean untransformed;

    // 이 문장이 이 turn 의 보관본(federation 적재 결과)을 짚었나. true 면 단독으로 재실행되지
    // 않는다 — 짚는 이름이 그 turn 에만 있던 것이라, 다른 맥락에서는 없거나 동명의 다른 것이다.
    private boolean federationAssembly;

    // 옛 turn 전용: 첨부가 SQL 에이전트에 들어가던 때, 이 문장이 대화 첨부 표(session DuckDB)만 읽었나.
    // 지금은 SQL 에이전트가 첨부를 보지 않아 세우는 곳이 없다 — 오늘의 turn 은 언제나 false 다.
    // 지우지 않는 까닭: exec:<i>:meta 로 남은 옛 turn 의 true 를 보고서·조립 저장이 아직 읽는다.
    private boolean attachment;

    // 대량 결과 streaming spill. true 면 result 의 행은 *표본*일 뿐이고
    // 전체 행은 durable store(quvi_text_store)에 이미 streaming 적재돼 있다 — JVM 힙에 전량을 들지
    // 않는다. 이때 totalRowCount 가 실제 전체 행 수다. false(기본)면 result 의 행이 전량이다.
    private boolean lazyStored;

    // lazyStored=true 일 때의 실제 전체 행 수 (result 는 표본이라 result.rowCount() 와 다르다).
    private int totalRowCount;

    // 소스(PROXY gateway)가 앞 행만 주고 뒤에 더 있다고 밝혔다 — result 의 행 수는 전체가 아니라 받은 수다. 뒤 행은
    // 행 경로가 문장을 다시 읽어 닿는다.
    private boolean sourceTruncated;

    // 시도 번호 — 응답 항목의 index 이자 결과 저장소 이름공간(exec:<execIndex>:*)이다. 실패한 시도도 센다.
    private int execIndex;

    // 행이 결과 저장소에 남았다 — 시도가 끝날 때 바로 저장한다. 두 번 확정하는 turn(되물음 재개)이
    // checkpoint 에서 복원한 둥근 행으로 정확한 행을 덮지 않게, 저장된 항목은 다시 쓰지 않는다.
    private boolean rowsStored;

    // 항목 전체(행 제외)가 저장소에 적혔다.
    private boolean persisted;

    // 실제로 돈 DB Source 자리. null 이면 DB 에서 다시 돌릴 수 없는 항목이다(문서 함수 조회·
    // federation assembly).
    private Long universeSourceId;

    @JsonAlias("noteCatalog")
    private boolean documentIndex;

    // federation extraction 의 load name. 적재가 거부된 extraction 은 null.
    private String loadName;

    // 실행에 쓴 시간(ms). 실행 전에 끊긴 시도는 null.
    private Long execTimeMs;

    // 다음 turn 재생에 extraction 을 그대로 되살리는 재료 — ExecuteSql 인자(load)와 응답의 loadedTable.
    private Map<String, Object> loadArgs;
    private String loadedTable;

    @JsonIgnore
    public boolean isFailed() {
        return errorCode != null || errorMessage != null;
    }

    @JsonIgnore
    public boolean isSuccessfulDataSql() {
        return !isFailed() && !documentIndex;
    }

    // 기존 생성자
    public QueryResult(String sqlQuery, List<ColumnMetadata> columnMetadata) {
        this.sqlQuery = sqlQuery;
        this.columnMetadata = columnMetadata;
        this.result = null;
    }

    // 전체 필드 생성자
    public QueryResult(String sqlQuery, List<ColumnMetadata> columnMetadata, SqlResult result) {
        this.sqlQuery = sqlQuery;
        this.columnMetadata = columnMetadata;
        this.result = result;
    }
}
