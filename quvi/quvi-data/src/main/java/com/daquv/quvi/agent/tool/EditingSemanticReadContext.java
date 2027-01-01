package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.agent.nl2sql.tool.SemanticReadContext;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sl.manifest.SemanticService;

import lombok.extern.slf4j.Slf4j;

/**
 * 편집 소비자 정책. version 은 session 의 target branch 라 <b>매 호출에</b> state 에서 읽고(승격·전환이
 * session 도중 일어난다), 질문 기준 좁히기는 걸지 않는다(안 보인 항목은 agent 가 있는 줄 모른 채 같은 것을
 * 새로 만든다).
 */
@Slf4j
public class EditingSemanticReadContext implements SemanticReadContext {

    private final SemanticService quviSemanticService;
    private final SqlServiceFactory sqlServiceFactory;
    private final QuviRuntimeConfiguration config;
    private final boolean showsAccessRulesAndMasking;

    public EditingSemanticReadContext(SemanticService quviSemanticService, SqlServiceFactory sqlServiceFactory,
                                      QuviRuntimeConfiguration config) {
        this(quviSemanticService, sqlServiceFactory, config, false);
    }

    /**
     * @param showsAccessRulesAndMasking 콘솔 대화 화면만 참 — 카드로 고치는 칸(EditTable 의 accessRules, EditColumn 의 Masking·키
     *                                   이름)의 지금 값을 agent 가 여기서 읽는다. 무인 agent 와 데이터 표면에는 싣지 않는다
     */
    public EditingSemanticReadContext(SemanticService quviSemanticService, SqlServiceFactory sqlServiceFactory,
                                      QuviRuntimeConfiguration config, boolean showsAccessRulesAndMasking) {
        this.quviSemanticService = quviSemanticService;
        this.sqlServiceFactory = sqlServiceFactory;
        this.config = config;
        this.showsAccessRulesAndMasking = showsAccessRulesAndMasking;
    }

    @Override
    public Long versionId(AgentDomainState state) {
        return state instanceof ToolState b ? b.getVersionId() : null;
    }

    @Override
    public SemanticLayerLoader loader(Long versionId) {
        return versionId == null
                ? null
                : new SemanticLayerLoader(config.getUserId(), quviSemanticService, versionId);
    }

    @Override
    public boolean showsAccessRulesAndMasking() {
        return showsAccessRulesAndMasking;
    }

    @Override
    public SqlAnalysisService sqlAnalysis(Long versionId) {
        if (versionId == null) {
            return null;
        }
        try {
            return sqlServiceFactory.createSqlAnalysis(config, versionId, quviSemanticService);
        } catch (Exception e) {
            // 분석기를 못 만들면 scope 는 미적용으로 degrade 한다 — read 도구가 분석기 부재로 hard-fail 하지 않는다.
            log.warn("[SL 조회] analyze client 생성 실패, expression scope 미적용: {}", e.toString());
            return null;
        }
    }
}
