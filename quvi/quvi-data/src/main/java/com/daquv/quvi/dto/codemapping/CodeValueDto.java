package com.daquv.quvi.dto.codemapping;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CodeValueDto {

    private Long id;
    private Long codeMappingId;
    private String name;
    private String codeValue;
    private String source;
    /** 같은 이름의 직접 입력 값에 가려진 수집 값 — 화면용 목록에만 실린다(값 목록·변환에는 가려진 값이 없다). */
    private Boolean shadowed;
    /** 가린 직접 입력 값의 코드 — {@code shadowed} 인 행에만. 페이지가 갈리면 가린 행이 같은 화면에 없다. */
    private String shadowedBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
