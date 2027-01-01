package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sl.manifest.CitationStrippingLoader;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sl.manifest.SemanticService;

/**
 * 질의 소비자 정책을 편집 표면의 조립 위에 — MCP 데이터 표면의 밖 agent 는 질의 agent 자리에 앉아 SQL 을 쓰므로, 그 사람에게
 * 닫힌 표와 컬럼은 없는 것으로 본다. version 은 state 가 들고 오는 그 사람 Universe 의 main 이고, 질문이 없어 좁히기는 걸지
 * 않는다. 설명의 인용 괄호는 질의 agent 처럼 벗겨서 준다 — 다만 읽은 글을 편집 도구로 고쳐 쓰는 사람에게는 원문을 준다.
 */
public class QueryReadContext extends EditingSemanticReadContext {

    private final SemanticService semanticService;
    private final QuviRuntimeConfiguration config;
    private final Long addressUniverseId;
    private final boolean keepsCitations;

    public QueryReadContext(SemanticService semanticService, SqlServiceFactory sqlServiceFactory,
                            QuviRuntimeConfiguration config) {
        this(semanticService, sqlServiceFactory, config, null, false);
    }

    /** @param addressUniverseId 구성요소 주소를 켠 배포에서 이 사람의 Universe — 아니면 null */
    public QueryReadContext(SemanticService semanticService, SqlServiceFactory sqlServiceFactory,
                            QuviRuntimeConfiguration config, Long addressUniverseId) {
        this(semanticService, sqlServiceFactory, config, addressUniverseId, false);
    }

    /** @param keepsCitations 같은 연결에서 operator tools 도 받는 사람인가 — 벗겨 주면 읽은 설명을 고쳐 쓰는 순간 인용이 사라진다 */
    public QueryReadContext(SemanticService semanticService, SqlServiceFactory sqlServiceFactory,
                            QuviRuntimeConfiguration config, Long addressUniverseId, boolean keepsCitations) {
        super(semanticService, sqlServiceFactory, config);
        this.semanticService = semanticService;
        this.config = config;
        this.addressUniverseId = addressUniverseId;
        this.keepsCitations = keepsCitations;
    }

    @Override
    public Long addressUniverseId() {
        return addressUniverseId;
    }

    // 상위는 ToolState 만 version 을 읽는다 — 데이터 표면의 state 는 그 타입이 아니라 상속만 하면 늘 null 이다.
    @Override
    public Long versionId(AgentDomainState state) {
        return state instanceof ExecuteSqlState s ? s.getVersionId() : null;
    }

    @Override
    public SemanticLayerLoader loader(Long versionId) {
        return versionId == null || keepsCitations
                ? super.loader(versionId)
                : new CitationStrippingLoader(config.getUserId(), semanticService, versionId);
    }

    @Override
    public boolean hidesUnqueryableTables() {
        return true;
    }
}
