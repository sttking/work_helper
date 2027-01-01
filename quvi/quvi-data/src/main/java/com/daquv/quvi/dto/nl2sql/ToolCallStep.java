package com.daquv.quvi.dto.nl2sql;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 도구 호출 한 건 — 이름과 인자, 그리고 그것이 실행됐는지 거부됐는지.
 *
 * <p>순번은 필드가 아니라 <b>리스트 순서</b>다: 응답이 싣는 것은 "이 호출에서 일어난 순서 있는 열"
 * 이고, 순번·턴 인덱스는 이것을 영속하는 쪽(eval 하네스)이 붙인다.
 *
 * <p>도구 <b>응답</b>은 담지 않는다 — 판정 입력이 아니고 셋 중 크기가 압도적이다.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ToolCallStep {

    private String tool;

    /** 호출 인자 JSON 원문 (도구가 인자를 안 받았으면 null). */
    private String arguments;

    /**
     * 남기는 사본 — 이 turn 이 가린 값과 Masking 컬럼에 견준 조건값을 가린 인자. 판정은 {@link #arguments} 원본으로 하고
     * 저장은 이것으로 한다. 응답 wire 에는 싣지 않는다.
     */
    @JsonIgnore
    private String maskedArguments;

    /**
     * 모델이 시도했으나 시스템이 막아 실행되지 않은 호출. 막힌 시도를 열에서 빼면 "차단이 작동한
     * 것"과 "그 경로를 애초에 건드리지 않은 것"이 같은 모양이 되어 Prohibited Call를 검증할 수 없다.
     */
    private boolean refused;

    public ToolCallStep(String tool, String arguments) {
        this.tool = tool;
        this.arguments = arguments;
    }
}
