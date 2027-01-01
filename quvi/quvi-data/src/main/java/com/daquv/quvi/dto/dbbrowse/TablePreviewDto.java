package com.daquv.quvi.dto.dbbrowse;

import java.util.List;
import java.util.Map;

/**
 * 테이블 데이터 미리보기 — 상한 N행.
 *
 * <p>전체 행 수는 싣지 않는다. 미리보기마다 {@code COUNT(*)} 를 돌리면 대형 테이블에 full scan 을
 * 걸게 되고, 카탈로그 통계 추정치는 이미 테이블 목록({@code DbBrowseTablesDto})이 들고 있다.
 *
 * @param rows      positional row-array. 값은 JSON 직렬화 가능한 형태로 정규화돼 있다
 *                  (날짜/BigDecimal → 문자열, 바이너리 → placeholder).
 * @param truncated 상한에 걸려 잘렸는지. true 면 실제 행 수는 {@code rows.size()} 보다 많다.
 * @param accessNotices 권한 셰이핑 고지 — {@code AccessNotices} 가 만든 문장 그대로다. 화면이 줄여 쓰지 않는다
 * @param accessRules   이 미리보기 문장에 들어간 Access Rule 의 사용자용 사본({@code AccessDisclosure}). 없으면 {@code null}
 */
public record TablePreviewDto(
        String schema,
        String tableName,
        List<PreviewColumn> columns,
        List<Object[]> rows,
        boolean truncated,
        boolean accessApplied,
        List<String> accessNotices,
        List<Map<String, Object>> accessRules) {

    public TablePreviewDto {
        accessNotices = accessNotices == null ? List.of() : List.copyOf(accessNotices);
    }

    /**
     * @param dataType     {@code ColumnType} 토큰 (DECIMAL 은 precision/scale 까지). vendor 타입명이 아니다 —
     *                     방언마다 다른 이름을 화면이 다시 해석하게 하지 않는다.
     * @param numeric      우측정렬 대상인지. <b>서버가 판정한다</b> — 클라이언트가 타입 이름을 부분 문자열로
     *                     재추측하면 {@code POINT} 가 {@code int} 에 걸려 숫자로 오분류된다.
     * @param nativeType   카탈로그가 준 vendor 타입명 (길이/소수자리 포함). {@code comment}·{@code nullable}·
     *                     {@code defaultValue} 와 함께 <b>테이블 미리보기에서만 채워진다</b> — SQL 편집기 결과는
     *                     임의 SELECT 라 대응하는 카탈로그 컬럼이 없다(전부 null).
     * @param defaultValue 카탈로그 기본값 표현식 원문. 값이 없으면 null.
     */
    public record PreviewColumn(String name, String dataType, boolean numeric, String comment,
                                String nativeType, Boolean nullable, String defaultValue) {
    }
}
