package com.daquv.quvi.dto.columnlabel;

import lombok.*;

import java.time.LocalDateTime;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ColumnLabelDto {
    private Long id;
    private String columnName;
    private String label;
    private String displayType;
    private Long universeId;
    private String universeName;
    private String status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private String reviewedBy;
    private LocalDateTime reviewedAt;
}
