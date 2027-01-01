package com.daquv.quvi.dto.eval;

import com.daquv.quvi.dto.query.SqlResult;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/**
 * 테스트 실행 결과 행 미리보기 — 상위 5 + (중략) + 하위 5.
 *
 * <p>SQL 결과 캐리어({@link SqlResult})에서 파생한 <b>표시 전용 projection</b> 이다 — legacy
 * row-object({@code List<Map>}) 로 되접지 않는다(재물질화는 {@code Nl2sqlLegacyResultAdapter}
 * 하나뿐). {@code columns} 는 헤더 순서의 컬럼명
 * (문자열), {@code head}/{@code tail} 은 positional 행 배열이다.
 *
 * <p>{@code totalRows <= 10} 이면 head 에 전체 행을 담고 tail 은 비운다(잘림 없음).
 * {@code totalRows > 10} 이면 head=앞 5행, tail=뒤 5행 (중간 생략은 totalRows 로 암시).
 *
 * <p>web_quvi 의 mirror DTO 와 {@code eval-result-renderer.js} 가 이 모양을 소비한다 —
 * JS 는 {@code columns} 로 {@code <th>} 를, {@code head[i][j]} positional 로 셀을 그린다.
 * 컬럼명이 문자열이라 {@code [object Object]} 가 나지 않는다(첫 행 {@code Object.keys} 대체).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ResultPreview {

    public static final int EDGE = 5;

    private int totalRows;
    private List<String> columns;
    private List<Object[]> head;
    private List<Object[]> tail;

    public static ResultPreview of(SqlResult result) {
        if (result == null) return null;
        List<String> columns = result.columnNames();
        List<Object[]> rows = result.rows();
        int total = rows.size();
        if (total <= EDGE * 2) {
            return new ResultPreview(total, columns, new ArrayList<>(rows), new ArrayList<>());
        }
        return new ResultPreview(total, columns,
                new ArrayList<>(rows.subList(0, EDGE)),
                new ArrayList<>(rows.subList(total - EDGE, total)));
    }
}
