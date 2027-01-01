package com.daquv.quvi.dto.sl;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SlSourceCommentsDto {
    /** false 면 기록이 없는 semantic table 이다 — "comment 가 없었다"({@code tracked=true} + 빈 값)와 다르다. */
    private boolean tracked;
    private String table;
    private Map<String, String> columns;
}
