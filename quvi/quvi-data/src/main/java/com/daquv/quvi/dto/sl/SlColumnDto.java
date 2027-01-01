package com.daquv.quvi.dto.sl;

import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.MaskFormat;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class SlColumnDto {
    @NotBlank
    private String name;
    @NotNull
    private ColumnVisibility visibility;
    private String type;
    private String label;
    private String description;
    private String column;
    /** 조회 조건 암호화 정책명. null 은 미변경, 빈 문자열은 지우기. */
    private String encKey;
    /** 결과 복호화 정책명. null 은 미변경, 빈 문자열은 지우기. */
    private String decKey;
    /** 가산성 enum 이름. null 은 미변경, 빈 문자열은 미선언으로 되돌리기. */
    private String additivity;
    /** Notation 패턴. null 은 미변경, 빈 문자열은 미선언으로 되돌리기. */
    private String notation;
    /** Display Type. null 은 미변경, 빈 문자열은 지정 해제. */
    private String displayType;
    /** 누구에게 가리는가({@link com.daquv.quvi.entity.MaskLevel} 이름). null 은 미변경. */
    private String maskLevel;
    /** Masking Format({@link MaskFormat#token()} — 목록의 이름 또는 규칙 JSON). null 은 미변경. */
    private String maskFormat;
    /** 미리보기 예시 JSON. null 은 미변경, 빈 문자열은 지움. */
    private String maskSamples;
    /** API 호출자가 가릴 때 쓸 정책명. null 은 미변경, 빈 문자열은 지움. */
    private String maskPolicy;
}
