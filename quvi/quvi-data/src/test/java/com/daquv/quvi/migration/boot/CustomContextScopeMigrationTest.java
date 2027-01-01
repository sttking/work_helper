package com.daquv.quvi.migration.boot;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScopes;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.agent.ContextScopeKind;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.agent.WiringVersioning;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-09-20, universe custom context의 agentTypes 가 version 행의 칸에서 Universe
 * 단위 저장소로 옮겨 갔다(그 뒤 다시 version 마다의 저장소로 옮겨 간다). 그 하루 사이에 main 에 적힌 값이 재기동으로 기본값(NL2SQL)이 되면 운영자
 * bot 용으로 돌려 둔 지시가 질의에 실린다. 두 번 돌아도 첫 결과를 지켜야 한다 — 아니면 그 뒤에 고친
 * 값이 재기동마다 옛 칸의 값으로 되돌아간다.
 */
class CustomContextScopeMigrationTest extends BaseUniverseIntegrationTest {

    @Autowired private CustomContextScopeMigration migration;
    @Autowired private WiringVersioning wiringVersioning;
    @Autowired private ContextScopeService contextScopeService;
    @Autowired private CustomContextScopes scopes;
    @Autowired private SlVersionService versionService;
    @Autowired private AgentCustomContextRepository repository;
    @Autowired private TextStoreService textStoreService;

    @Test
    void mainRowValue_movesToTheUniverse_andIsNotOverwrittenByASecondRun() {
        Long universeId = universeIdFor(1);
        Long mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        AgentCustomContext forBot = item(mainVersionId, "편집 원칙");
        AgentCustomContext untouched = item(mainVersionId, "숫자 표기");
        textStoreService.write(TextStoreEntityType.AGENT_CUSTOM_CONTEXT,
                String.valueOf(forBot.getId()), "pipelineTypes", "BOT");

        migration.migrate(universeId);
        wiringVersioning.migrateLegacyScopes(universeId);

        assertThat(scopes.of(forBot).agentTypes()).containsExactly(AgentType.BOT);
        assertThat(scopes.of(untouched).agentTypes()).containsExactly(AgentType.NL2SQL);

        // main 의 값은 merge 로 바뀐다 — 여기서는 그 결과를 저장소에 바로 적는다.
        contextScopeService.set(ContextScopeKind.CUSTOM_CONTEXT, mainVersionId, forBot.getTitle(),
                Set.of(AgentType.ORCHESTRATOR));
        migration.migrate(universeId);
        wiringVersioning.migrateLegacyScopes(universeId);

        assertThat(scopes.of(forBot).agentTypes()).containsExactly(AgentType.ORCHESTRATOR);
    }

    private AgentCustomContext item(Long versionId, String title) {
        return repository.saveAndFlush(AgentCustomContext.builder()
                .versionId(versionId).ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)
                .kind(AgentCustomContextKind.MEMORY).title(title).priority(0).build());
    }
}
