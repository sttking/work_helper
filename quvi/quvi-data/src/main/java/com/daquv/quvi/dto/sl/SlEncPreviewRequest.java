package com.daquv.quvi.dto.sl;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class SlEncPreviewRequest {

    /** 비우면 서버가 그 테이블을 참조하는 gold SQL 을 표본으로 고른다. */
    private String sql;
}
