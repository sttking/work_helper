package com.daquv.quvi.dto.report;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ReportDetailResponse {
    private Long reportId;
    private String title;
    private String userQuestion;
    private String sqlQuery;
    /** 서버가 응답 시점에 templateSource + datasets 로 새로 렌더한 HTML. iframe srcdoc 용. */
    private String htmlTemplate;
    private String columnMetadata;
    private String templateSource;
    private String datasetsJson;
    private String formatFieldsJson;
    private Long bookmarkId;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    /**
     * 화면이 여는 스냅샷이 마지막으로 바뀐(저장·갱신) 시각. {@link #updatedAt} 이 아니다 — 그것은 제목·공유에도 움직이고
     * 갱신에는 안 움직인다. 시각을 적기 전에 쓴 스냅샷이면 null.
     */
    private LocalDateTime refreshedAt;
    /**
     * 자동 갱신이 켜져 있는가. 액션 바가 이 값 하나로 켬/끔 표시를 그린다 — 설정 전체를 받으려면
     * 감시 후보 분석(외부 홉)이 딸려 와서, 보고서를 여는 것마다 그 비용이 붙는다.
     */
    private boolean autoRefreshEnabled;
    @JsonUnwrapped
    private ReportAccessView access;
    /**
     * 다시 조회한 결과가 <b>전 dataset 0행</b>인가. 화면이 "데이터가 없다" 와 "내 권한 범위 안에
     * 해당하는 행이 없다" 를 가르는 값이다 — 앞의 것은 보고서가 비었다는 뜻이고 뒤의 것은
     * 보고서는 멀쩡한데 내가 볼 수 있는 행이 없다는 뜻이라, 사용자가 할 일이 정반대다.
     * {@link ReportAccessView#reexecuted()} 가 거짓이면 언제나 거짓이다.
     */
    private boolean emptyForViewer;
    /**
     * 이 화면 위에 서는 사용자 문장 — 공유 보고서라는 사실과, 그 실행에 권한 셰이핑이 걸렸다는
     * 고지({@code AccessNotices}). 소유자에게는 비어 있다.
     */
    private List<String> notices;
}
