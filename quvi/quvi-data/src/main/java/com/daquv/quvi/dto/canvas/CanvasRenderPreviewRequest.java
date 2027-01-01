package com.daquv.quvi.dto.canvas;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

// reportId 있으면 storage 직전 snapshot을 read-only 재사용 (SQL 재실행 없음); 없으면 rawDataJson 사용.
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class CanvasRenderPreviewRequest {
    private String templateSource;
    private String rawDataJson;
    private String datasetsJson;
    private String columnMetadata;
    private Long reportId;
}
