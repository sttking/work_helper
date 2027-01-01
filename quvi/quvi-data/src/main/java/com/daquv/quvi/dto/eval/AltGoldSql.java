package com.daquv.quvi.dto.eval;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 대체 gold 하나 — SQL 과 <b>그것이 어떤 정의 선택을 대표하는가</b>.
 *
 * <p>저장 모양은 케이스 text_store 의 JSON 배열 원소다. 옛 모양(문자열 원소)은 이유 없이 읽히고, 새로
 * 등록되는 것부터 이유가 걸린다 — 기존 행을 일괄 변환해 이유를 채우지 않는다(사람이 대지 않은 이유가
 * 자동으로 채워진다).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AltGoldSql {
    private String sql;
    /** null/blank = 이유 없이 등록된 옛 대체 gold. */
    private String reason;
}
