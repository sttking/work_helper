package com.daquv.quvi.service.sl.drift;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.Locale;

/**
 * Drift 표시 하나. {@link #key} 가 정체다 — 같은 자리(DB Source·schema·table·column·종류)를 다음 읽기가 다시 보면 같은 표시를 잇는다.
 * schema 는 Semantic Table 이 적어 둔 값 그대로(비었으면 빈 값)라 Semantic Table 의 schema 를 바꾸면 다른 표시가 된다.
 */
@Getter
@Setter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class DriftFlag {
    private String key;
    private DriftKind kind;
    private Long universeSourceId;
    private String schemaName;
    private String tableName;
    private String column;
    private String semanticTableName;
    private String semanticColumnName;
    private LocalDateTime firstSeenAt;
    private LocalDateTime lastSeenAt;
    private LocalDateTime resolvedAt;
    /** 연속으로 본 읽기 수. */
    private int streak;
    private DriftStatus status;
    // COMMENT_CHANGED 에만 — 기록된 comment, 지금 comment, 지금 description.
    private String recordedComment;
    private String currentComment;
    private String description;

    static String keyOf(DriftKind kind, Long universeSourceId, String schemaName, String tableName, String column) {
        return kind.name() + "|" + universeSourceId + "|" + lower(schemaName) + "|" + lower(tableName) + "|" + lower(column);
    }

    private static String lower(String v) {
        return v == null ? "" : v.toLowerCase(Locale.ROOT);
    }
}
