package com.daquv.quvi.dto.report;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Report refresh 응답 — server-render 한 HTML 과 dataset 메타.
 *
 * <p>{@code htmlTemplate} 은 view spec + lazy-fetch override script 를 담은 rendered HTML.
 * dataset rows 자체는 응답에 inline 되지 않고, iframe 안 chart JS 의
 * {@code fetch('/api/datasets/dataset_N')} 호출이 postMessage 로 parent 에 위임되어
 * parent 가 server storage 에서 chip 별 row 를 따로 꺼내 회신한다.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ReportRefreshResponse {

    private Long reportId;
    private String title;
    private String userQuestion;
    private String sqlQuery;

    /** view spec + lazy-fetch override script 로 합쳐진 server-render 결과 (iframe srcdoc 용). */
    private String htmlTemplate;

    private String columnMetadata;
    private String templateSource;

    /** datasetsJson — dataset 메타 (label 등). rawData 는 항상 stripped. */
    private String datasetsJson;
    private String formatFieldsJson;

    private Long bookmarkId;
    private String workflowId;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    /** 스냅샷이 마지막으로 바뀐 시각 — 이번 갱신이 새 행을 하나도 얻지 못했으면 앞 갱신의 시각이고, 적힌 시각이 없으면 null */
    private LocalDateTime refreshedAt;

    /** dataset별 메타 — 클라이언트가 dataset 칩 UI 렌더에 사용. */
    private List<DatasetMeta> datasets;

    /** 갱신한 사람의 화면에 지금 보이는 행의 고지 — 화면은 열 때 받은 고지를 이것으로 바꾼다. */
    private List<String> notices;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class DatasetMeta {
        private int idx;
        private String label;
        private String userQuestion;
        private int rowCount;
        /** 이 dataset 이 거절된 사유(관문 거부·실행 주체 전환 실패). 거절되면 옛 스냅샷으로 되돌리지 않고 비운다 */
        private String refusal;
        /** 이 dataset 의 실행이 끝나지 못했다(거절 포함) — 갱신은 던지지 않고 옛 스냅샷을 둔 채 응답하므로, 자동 갱신은 이것으로 실패를 안다 */
        private boolean failed;
        /** 새 행을 얻지 못해(실행 실패, 또는 성공했으나 0행) 앞 스냅샷의 행을 그대로 두었다 — 0행으로 끝난 실행은 {@code failed} 가 아니라 이것만으로 안다 */
        private boolean keptEarlierRows;
        /** 이 dataset 의 문장에 실제로 들어간 Access Rule 의 사용자용 사본({@code AccessDisclosure}). 셰이핑이 없으면 null */
        private List<Map<String, Object>> accessRules;
    }
}
