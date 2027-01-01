package com.daquv.quvi.dto.nl2sql;

import java.util.ArrayList;
import com.fasterxml.jackson.annotation.JsonAlias;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.dto.query.ColumnMetadata;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 응답 SQL 목록의 항목 하나 — ExecuteSql 시도 하나다. 실패도 항목이다.
 *
 * <p>{@code result} 는 응답을 내보내기 직전 임계 처리가 채운다({@code Nl2sqlResultRefBuilder}). in-process
 * 소비자는 {@code carrier} 를 읽는다 — lazy 항목이면 carrier 가 없고 행은 결과 저장소에만 있다.
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class Nl2sqlSqlItem {

    /**
     * 이 항목의 행이 있는 답 — 이 응답 밖의 답일 때만 선다(chat 의 Orchestrator 가 데이터 표면에 맡긴 답의 표). 비면 이 응답의
     * {@code workflowId} 다. 행 경로·내려받기·보고서 출처는 이 좌표로 짚는다.
     */
    private String workflowId;
    private int index;
    private String generatedSql;
    private String unshapedSql;
    private String executableSql;
    private Long universeSourceId;
    @JsonAlias("noteCatalog")
    private Boolean documentIndex;
    private String loadName;
    private List<Column> columns;
    private Result result;
    private Long execTimeMs;
    private List<ExecutionRewrite> rewrites;
    private JsonNode queryBreakdown;
    private JsonNode evidence;
    // 이 SQL 에 실제로 들어간 Access Rule — Semantic Table 이름·종류·사용자용 설명만(AccessDisclosure). 없으면 셰이핑 없음.
    private List<Map<String, Object>> accessRules;
    private Error error;

    /** 분해와 같은 분석의 구조 신호(has_cte 등) — 질의 유형 판정용. 없으면 null. */
    @JsonIgnore
    private Map<String, Boolean> sqlFeatures;

    /** 힙에 든 행. lazy 항목·실패·행이 없는 설정이면 null. */
    @JsonIgnore
    private SqlResult carrier;

    /** 라벨 resolve 가 채우는 내부 컬럼 정보 — wire 의 {@code columns} 는 이것에서 만든다. */
    @JsonIgnore
    private List<ColumnMetadata> columnMetadata;

    /** 행이 결과 저장소에만 있다(spill). */
    @JsonIgnore
    private boolean lazy;

    /** 행이 결과 저장소에 남았다 — lazy 로 보내도 행 경로가 답한다. */
    @JsonIgnore
    private boolean rowsStored;

    /** 전체 행 수 — lazy 여도 정확하다. 소스가 앞 행만 준 항목({@code more})이면 받은 행 수다. 행이 없는 항목이면 null. */
    @JsonIgnore
    private Integer rowCount;

    /** 소스가 앞 행만 주고 뒤에 더 있다고 밝혔다 — 뒤 행은 행 경로가 문장을 다시 읽어 닿으므로 늘 lazy 로 보낸다. */
    @JsonIgnore
    private boolean more;

    /** 실행 없는 모드의 항목 — {@code executableSql} 은 호출자가 직접 돌릴 본문이다. */
    @JsonIgnore
    private boolean handOff;

    /** 이 turn 의 보관본을 짚는 문장(federation assembly) — 단독 재실행이 안 된다. */
    @JsonIgnore
    private boolean dependent;

    /** {@code mask}·{@code maskPolicy} 는 {@link ColumnMetadata} 의 같은 이름 칸과 같다. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Column(String name, String label, String type, String physicalType, String mask, String maskPolicy) {

        public Column(String name, String label, String type, String physicalType) {
            this(name, label, type, physicalType, null, null);
        }
    }

    /**
     * @param downloads 행이 결과 저장소에 남은 항목만 — 내려받기 경로는 저장된 항목만 답한다
     * @param hasMore   {@code rowCount} 뒤에 행이 더 있다 — 소스가 앞 행만 준 항목이다. 이때 {@code rowCount} 는 받은 행 수다
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Result(Integer rowCount, List<Object[]> rows, Ref ref, Downloads downloads, boolean hasMore) {

        public Result(Integer rowCount, List<Object[]> rows, Ref ref, Downloads downloads) {
            this(rowCount, rows, ref, downloads, false);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Ref(String href, int pageSize) {
    }

    /**
     * 그 항목의 행 전부를 파일로 받는 자리 — 받는 쪽은 사람이다.
     *
     * @param links 사람이 로그인해 여는 절대 URL — 그 답의 Universe 사람에게 그 사람의 권한으로 열리고
     *              {@code DownloadLinkSigner#TTL} 뒤 닫힌다
     * @param paths 호출 시스템이 자기 key 와 {@code X-Quvi-User-Id} 로 부르는 REST 경로
     */
    public record Downloads(Files links, Files paths) {
    }

    public record Files(String csv, String xlsx) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Error(String code, String message) {
    }

    @JsonIgnore
    public boolean isSuccess() {
        return error == null;
    }

    @JsonIgnore
    public boolean isDocumentIndexItem() {
        return Boolean.TRUE.equals(documentIndex);
    }

    @JsonIgnore
    public boolean isSuccessfulDataSql() {
        return isSuccess() && !isDocumentIndexItem();
    }

    @JsonIgnore
    public boolean hasRows() {
        return rowCount != null && rowCount > 0;
    }

    /** 사람에게 나가는 사본 — 행 캐리어와 error 문구만 갈아 끼운다. */
    public Nl2sqlSqlItem copy() {
        return toBuilder()
                .columns(columns == null ? null : new ArrayList<>(columns))
                .rewrites(rewrites == null ? null : new ArrayList<>(rewrites))
                .queryBreakdown(queryBreakdown == null ? null : queryBreakdown.deepCopy())
                .evidence(evidence == null ? null : evidence.deepCopy())
                .accessRules(accessRules == null ? null : new ArrayList<>(accessRules))
                .build();
    }
}
