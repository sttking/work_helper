package com.daquv.quvi.dto.savedsql;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class SavedSqlBindingSaveResponse {
    private Long bookmarkId;
    private String sqlTemplate;
    private LocalDateTime createdAt;
}
