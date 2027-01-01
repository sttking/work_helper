package com.daquv.quvi.dto.report;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 감시 대상 하나 — 테이블과 그 워터마크 식.
 *
 * <p>{@code expression} 은 null 가능하고 그때 probe 는 행 수만 본다. 시각 컬럼이 없는 테이블에
 * 아무 숫자 컬럼이나 {@code MAX} 를 거는 것보다 덜 정확하되 안 틀리는 쪽을 택한 결과다.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class WatermarkTarget {

    private String table;

    private String expression;

    /**
     * 이 테이블을 읽는 dataset 이 도는 좌표(DbSource id). probe 는 거기서 돈다 — 소스가 여럿인 보고서에서
     * 다른 소스로 쏘면 실패하거나, 같은 이름의 다른 테이블을 재고 "변경 없음"이라 답한다. null 은 이 칸이 생기기
     * 전에 저장된 대상이고 그때는 보고서의 첫 좌표에서 잰다.
     */
    private Long sourceId;

    public WatermarkTarget(String table, String expression) {
        this(table, expression, null);
    }

    public boolean isUsable() {
        return table != null && !table.isBlank();
    }
}
