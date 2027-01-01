package com.daquv.quvi.dto.dbbrowse;

import java.util.List;
import java.util.Map;

/**
 * SQL 편집기 실행 결과 — 상한 N행.
 *
 * <p>컬럼 헤더는 {@link TablePreviewDto.PreviewColumn} 을 그대로 쓴다 — 두 결과가 화면 좌우에 같은
 * 그리드로 뜨므로 shape 가 갈리면 렌더러를 두 개 들고 있어야 한다. 다만 코멘트는 항상 null 이다
 * (임의 SELECT 의 출력 컬럼은 카탈로그 컬럼과 1:1 이 아니다).
 *
 * @param truncated     상한에 걸려 잘렸는지. true 면 실제 결과는 {@code rows.size()} 보다 많다.
 * @param accessNotices    권한 셰이핑 고지 — 화면에 <b>그대로</b> 내보내는 완성 문장이다
 *                      ({@code AccessNotices} 가 정본. 화면이 조립하거나 고쳐 쓰지 않는다).
 *                      비어 있는 것이 "셰이핑 없음" 의 정상값이고, {@code accessApplied} 와 같은
 *                      사실을 말하되 이쪽은 왜곡 문맥까지 담는다.
 * @param accessRules   이 문장에 실제로 들어간 Access Rule 의 사용자용 사본({@code AccessDisclosure}) —
 *                      대화 답변의 같은 field 와 같은 모양이다. 셰이핑이 없으면 {@code null}.
 * @param resolvedNames 실행 전에 풀린 SL 이름들. 비어 있으면 사용자가 쓴 문장이 그대로 돌았다는 뜻이다.
 */
public record SqlQueryResultDto(
        List<TablePreviewDto.PreviewColumn> columns,
        List<Object[]> rows,
        boolean truncated,
        boolean accessApplied,
        List<String> accessNotices,
        List<Map<String, Object>> accessRules,
        List<ResolvedName> resolvedNames) {

    public SqlQueryResultDto {
        accessNotices = accessNotices == null ? List.of() : List.copyOf(accessNotices);
        resolvedNames = resolvedNames == null ? List.of() : List.copyOf(resolvedNames);
    }

    /**
     * 실행 전 이름 치환 하나. RLS 주입과 달리 <b>원문에 앵커가 있는 치환</b>이라
     * from→to 로 되짚을 수 있고, 그래서 실행문 자체를 화면에 돌려주지 않아도 된다(RLS 술어·
     * placeholder 가 섞여 나가지 않는다).
     *
     * @param kind {@code TABLE} · {@code COLUMN} · {@code EXPRESSION}
     */
    public record ResolvedName(String kind, String from, String to) {
    }
}
