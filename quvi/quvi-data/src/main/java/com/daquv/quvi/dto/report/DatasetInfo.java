package com.daquv.quvi.dto.report;

import java.util.List;
import java.util.Map;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.dto.query.SqlResult;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

// ignoreUnknown: 실험 키(periodMode 등)를 걷어낸 뒤에도 옛 datasetsJson 이 그대로 읽히게 한다.
@JsonIgnoreProperties(ignoreUnknown = true)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class DatasetInfo {
    private String label;
    private String userQuestion;
    private String sqlQuery;
    private String columnMetadata;
    /**
     * dataset 실행 결과 — SQL 결과 캐리어({@link SqlResult}: header + positional row-array).
     * datasetsJson 으로 round-trip 될 때는 항상 null 로 strip 된다(메타만 영속) — rawData 는
     * {@code ReportDataStorageService} durable store 로만 실려 나간다.
     */
    // setter 가 없어(storedRows 의 함정) wire·datasetsJson 은 field 로 읽는다.
    @JsonProperty
    @Setter(AccessLevel.NONE)
    private SqlResult rawData;

    /**
     * 행이 힙 한도를 넘어 저장소에 따로 사는가. 있으면 {@link #rawData} 는 앞부분이고 전체 행은 이 좌표에
     * 있다 — 전체 행 수는 {@link #totalRows()} 다. wire 로는 나가지도 들어오지도 않는다.
     *
     * <p>함정: {@link #rawData} 만 바꾸고 이 값을 두면 저장이 새 앞부분과 옛 행을 한 dataset 으로 묶는다.
     * 그래서 둘 다 setter 가 없고, 행을 바꾸는 자리는 {@link #setRows} 나 {@link #adoptRows} 로 둘을 함께 바꾼다.
     */
    @JsonIgnore
    @Setter(AccessLevel.NONE)
    private StoredRows storedRows;

    /**
     * 이 행을 사람에게 낼 때 가릴 컬럼(위치 → 형식) — 운영자용과 일반 사용자용. {@link #rawData} 는 늘
     * 원본이다. 판정은 SQL 을 실행한 자리가 굳히고 스냅샷과
     * 함께 저장된다. wire 로는 나가지도 들어오지도 않는다.
     */
    @JsonIgnore
    private Map<Integer, MaskFormat> operatorMask;
    @JsonIgnore
    private Map<Integer, MaskFormat> userMask;

    /**
     * 이 행을 낸 문장에 실제로 들어간 Access Rule 의 사용자용 사본({@code AccessDisclosure}) — 셰이핑이 없었으면 null.
     * Masking 판정처럼 실행한 자리가 굳히고 스냅샷과 함께 저장된다. wire 로 들어오지 않는다: 화면이 보낸 값을 믿으면 행과
     * 다른 규칙이 이 행을 좁힌 것으로 말해진다.
     */
    @JsonIgnore
    private List<Map<String, Object>> accessRules;
    private Long bookmarkId;

    /**
     * 이 데이터셋이 나온 답변 turn. 화면이 실어 보내는 값이고 datasetsJson 으로 round-trip 한다.
     * null 은 결측이 아니라 <b>turn 출처 없음</b>이다(손으로 연 탭·과정 탭·표 미리보기).
     */
    private String sourceWorkflowId;

    /** 그 turn 의 어느 SQL 항목에서 왔는가({@code sqls[].index}). 자립 판정에만 쓴다. */
    private Integer sourceIndex;

    /** 그 turn 의 SQL 을 고쳐서 실어 왔는가. */
    private Boolean sourceSqlEdited;

    /**
     * 대화 첨부 표에서 온 데이터셋 — SQL 을 다시 돌리지 않고 그 turn 의 행을 쓴다. <b>표시 전용</b>이다:
     * 서버는 이 값을 믿지 않고 매번 출처 turn 에서 다시 판정한다({@code ReportAttachmentRows}). 화면이
     * 보낸 값이 판정을 대신하면, 공유 보고서가 여는 사람 권한 재실행 대신 소유자 행을 내주게 된다.
     */
    private Boolean fromAttachment;

    // 아래 셋은 저장이 받기만 하는 선언이라 어떤 JSON 으로도 쓰지 않는다 — Saved SQL 을 만들지 않고 지나가는 데이터셋(첨부 표,
    // 빈 SQL)에 남은 값이 datasetsJson 에 실려 화면으로 돌아가면, 다음 저장이 옛 선언으로 Saved SQL 을 다시 만든다.

    /**
     * 이 데이터셋을 낸 Data Endpoint — Canvas 초안이 실어 온다. 저장은 그 Saved SQL 의 템플릿·파라미터를 복사하고 이 값을 비운다.
     */
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String endpointId;

    /**
     * chip SQL 대화상자에서 사람이 고친 템플릿과 파라미터 선언({@code [{name,type,default,values}]}). 저장은 분석하지 않고 이것으로
     * Saved SQL 을 만든 뒤 둘을 비운다 — 저장한 뒤의 정본은 Saved SQL 이다.
     */
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String sqlTemplate;
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String parametersJson;

    /** 결과의 전체 행 수 — 앞부분만 든 dataset 이면 저장소에 있는 행까지 센다. */
    public int totalRows() {
        if (storedRows != null) return storedRows.totalRows();
        return rawData == null ? 0 : rawData.rowCount();
    }

    /** 실행 1회의 행으로 바꾼다. {@code stored} 가 null 이면 {@code rows} 가 전부다. */
    public void setRows(SqlResult rows, StoredRows stored) {
        this.rawData = rows;
        this.storedRows = stored;
    }

    /**
     * 다른 dataset 이 든 행을 그대로 받는다 — 앞부분·저장소 좌표·Masking 판정·적용된 Access Rule 을 함께. 판정은 그 행을 낸 실행의
     * 것이어야 한다: 받는 쪽은 wire 에서 파싱돼 판정이 비었거나 다른 SQL 의 컬럼 위치를 들고 있다.
     */
    public void adoptRows(DatasetInfo from) {
        setRows(from.getRawData(), from.getStoredRows());
        this.operatorMask = from.getOperatorMask();
        this.userMask = from.getUserMask();
        this.accessRules = from.getAccessRules();
    }
}
