package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.RequestAttributes;

import java.util.LinkedHashSet;
import java.util.Set;

import lombok.Builder;

/**
 * Semantic SQL 하나의 실행 요청.
 *
 * <p><b>요청자는 후처리를 고르지 않는다.</b> 여기에 "이름 해소를 걸까" 같은 항목이 없는 것이 그
 * 뜻이다 — 어휘를 선언하면 무엇이 걸릴지는 정해져 있고, 고를 수 있으면 또 빠뜨린다. 여기 있는
 * 것들은 전부 <b>누가·어디로 실행하는가</b>이거나, 호출자가 이미 만들어 둔 자원이다.
 *
 * <p>⛔ 후처리 층을 켜고 끄는 필드를 더하지 말 것. 그것이 지금 갈라져 있던 원인이다.
 *
 * @param sql             사람 또는 에이전트가 쓴 원문. 후처리 전 본문이다
 * @param userId          실행 주체. 권한 셰이핑이 이것으로 걸린다
 * @param attributes      이번 요청이 신원과 함께 실어 온 속성. Access Rule 의 {@code {{변수}}} 가 이것으로
 *                        채워지고 {@code deny} 조건이 이것으로 판정된다. {@code null} 이면 없는 것과
 *                        같다 — 남은 placeholder 는 종전대로 filler 로 가거나 fail-closed 다
 * @param connection      기본 좌표 — 문장이 semantic table 을 하나도 안 짚었을 때 갈 곳
 * @param versionId       이 문장을 풀 Semantic Layer version. {@code null} 이면 {@code connection} 이 속한
 *                        Universe 의 main version 을 쓴다(저장물 재실행 표면). 이름 해소와 권한 셰이핑이
 *                        <b>같은 값</b>을 봐야 한다 — 갈리면 A version 이름으로 편 문장에 B version 규칙이 걸린다
 * @param option          실행 모드. 권한 셰이핑의 게이트와 placeholder 처분이 여기에 걸린다
 * @param dialect         호출자가 이미 아는 방언. {@code null} 이면 연결에서 푼다 — 연결이 방언을
 *                        못 내는 자리(부분 구성)에서 실행 전체가 죽지 않게 하는 쪽이다
 * @param analysis        호출자가 이미 든 분석기. {@code null} 이면 좌표의 방언으로 만든다
 * @param accessShaper    호출자가 이미 든 셰이퍼. {@code null} 이면 좌표의 방언으로 만든다
 * @param followsSource   참조 semantic table 이 다른 소스를 가리킬 때 <b>그리로 옮겨 실행할 수 있는가</b>.
 *                        에이전트는 연결을 바꿔 실행하고, 화면 하나에 매인 표면은 갈 곳이 없어
 *                        거부한다. 후처리 선택이 아니라 호출자의 능력 선언이다
 * @param shapeTimeoutMs  권한 셰이핑 한 번에 허용할 시간(ms). 0 이하면 상한 없음. 채점 배치처럼
 *                        한 스레드가 수천 번 도는 자리만 상한을 둔다
 * @param browsesDatabase true 는 DB 브라우저 편집기뿐이다 — 그 화면은 semantic schema 가 아니라 데이터베이스 전체를 읽으므로
 *                        semantic schema 밖 판정을 받지 않는다. 후처리 선택이 아니라 표면의 정체 선언이다
 */
@Builder
public record SemanticSqlRequest(
        String sql,
        String userId,
        RequestAttributes attributes,
        DbSource connection,
        Long versionId,
        SqlExecutionOption option,
        String logCtx,
        String dialect,
        SqlAnalysisService analysis,
        AccessShaper accessShaper,
        boolean followsSource,
        long shapeTimeoutMs,
        boolean browsesDatabase) {

    public SemanticSqlRequest {
        attributes = attributes != null ? attributes : RequestAttributes.empty();
        option = option != null ? option : SqlExecutionOption.EXECUTE;
        logCtx = logCtx != null ? logCtx : "sql";
    }
}
