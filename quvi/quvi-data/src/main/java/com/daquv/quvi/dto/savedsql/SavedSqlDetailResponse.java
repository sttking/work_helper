package com.daquv.quvi.dto.savedsql;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class SavedSqlDetailResponse {
    private Long bookmarkId;
    private String userId;
    private String sqlTemplate;
    private String originalSql;
    private String formatFieldsJson;
    private String originalQuestion;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    /** 자리를 누가 정했나 — 이 값이 생기기 전 행은 null. */
    private ParameterOrigin parameterOrigin;

    public SavedSqlDetailResponse(Long bookmarkId, String userId, String sqlTemplate, String originalSql,
                                  String formatFieldsJson, String originalQuestion, LocalDateTime createdAt,
                                  LocalDateTime updatedAt) {
        this(bookmarkId, userId, sqlTemplate, originalSql, formatFieldsJson, originalQuestion, createdAt, updatedAt,
                null);
    }
}
