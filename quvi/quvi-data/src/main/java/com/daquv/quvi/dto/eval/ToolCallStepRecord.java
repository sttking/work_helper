package com.daquv.quvi.dto.eval;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 영속 대상 Trajectory 한 걸음 — 호출 하나에 하네스가 두 좌표(턴 인덱스·순번)를 붙인 것.
 *
 * <p>{@code turnIndex} 는 멀티턴 케이스의 턴 번호(단일 턴이면 0), {@code seq} 는 <b>그 턴 안에서의</b>
 * 0-based 순번이다. 둘 다 있어야 케이스 전체에서 호출 하나가 유일하게 식별된다.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ToolCallStepRecord {

    private int turnIndex;
    private int seq;
    private String tool;
    /** 호출 인자 JSON 원문. 목록/run-detail 응답에는 싣지 않는다(FULL 상세 전용). */
    private String arguments;

    /**
     * 결과에 저장하는 인자 — 가린 사본({@code ToolCallStep#maskedArguments}). null 이면 인자를 저장하지 않는다: 원본이
     * 대신 저장되면 Masking 컬럼의 조건값이 남는다. 응답에는 싣지 않는다.
     */
    @JsonIgnore
    private String maskedArguments;

    /**
     * 모델이 시도했으나 시스템이 막아 실행되지 않은 호출. Prohibited Call의 판정 입력이다 — 부재로는
     * "차단이 작동한 것"과 "그 경로를 안 건드린 것"을 가를 수 없다.
     */
    private boolean refused;
}
