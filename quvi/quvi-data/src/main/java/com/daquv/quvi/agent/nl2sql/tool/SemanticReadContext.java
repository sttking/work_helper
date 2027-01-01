package com.daquv.quvi.agent.nl2sql.tool;

import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;

/**
 * SL 상세 조회 도구의 소비자별 정책. 질의(NL2SQL)와 편집(operator tools)이 같은 도구를 쓰고, 둘이 갈리는
 * 것은 전부 여기 모인다 — 어느 version 을 읽는지, 무엇으로 좁히는지.
 *
 * <p><b>계약</b>: {@link #versionId} 는 매 호출마다 평가된다. 조립 시점에 version 을 고정하면 편집
 * session 이 fork 로 승격되거나 사람이 branch 를 바꾼 뒤의 조회가 옛 version 을 읽어, agent 가 지금
 * branch 에 없는 등록 현황을 보고 편집을 시도한다.
 */
public interface SemanticReadContext {

    /** 이 호출이 읽을 SL version. null 이면 조회 자체가 성립하지 않는다. */
    Long versionId(AgentDomainState state);

    /** null 이면 조회 불가로 판정된다. */
    SemanticLayerLoader loader(Long versionId);

    /** expression scope 정밀 판정(SQL 분석)용. null 이면 인증 컨텍스트 경로. */
    default SqlAnalysisService sqlAnalysis(Long versionId) {
        return null;
    }

    /** null/blank 면 top-K 좁히기를 걸지 않는다 — cross-table 누출을 걷는 scope 필터는 그대로 돈다. */
    default String narrowingQuery(AgentDomainState state) {
        return null;
    }

    /**
     * SELECT 할 컬럼이 하나도 없는 표를 응답에서 뺄지. 기본값 <b>아니오</b> — 편집 소비자다.
     *
     * <p>질의 소비자는 뺀다: 이름만 남으면 agent 가 가려진 컬럼을 추측해 쓴다. 편집 소비자는 그대로
     * 본다: 표를 빼면 거기 걸린 expression 이 응답에 안 실리고, agent 는 안 보인 항목을 있는 줄 모른 채
     * 같은 것을 새로 만든다.
     */
    default boolean hidesUnqueryableTables() {
        return false;
    }

    /**
     * 표마다 Access Rule 을, 컬럼마다 Masking 과 키 이름을 응답에 실을지. 기본값 <b>아니오</b>.
     *
     * <p>함정: 고치는 편집 소비자(콘솔 대화 화면)만 켠다 — MCP 데이터 표면에서 켜면 규칙의 식과 키 이름이 밖의 client 로 나가고,
     * 고치지 않는 소비자에게는 모든 조회가 쓰지 않을 칸만큼 길어진다.
     */
    default boolean showsAccessRulesAndMasking() {
        return false;
    }

    /**
     * 응답의 표·컬럼·expression·join 에 자기 주소({@code uri})를 실을 때 그 주소가 붙는 Universe 의 id — null 이면 싣지 않는다(기본).
     * 기본이 null 인 것이 주소를 켜지 않은 배포의 응답이 종전과 같다는 약속이다.
     */
    default Long addressUniverseId() {
        return null;
    }
}
