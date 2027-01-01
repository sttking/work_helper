package com.daquv.quvi.service.agentcustomcontext;

import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agent.ContextScopeKind;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.sl.BaseSlIntegrationTest;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.EnumSet;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Universe 소유 항목을 지우면 그 항목의 대상 agent 와 실릴 node 가 그 version 의 배선에서도 빠진다.
 * 배선은 행이 아니라 version 에 이름으로 붙어 있어, 행만 지우면 없는 항목의 배선이 Branch 에 남아 merge 로 main 에 오르고
 * 이후 fork 마다 복사된다. 지운 Branch 밖의 version(main)의 배선은 merge 전까지 그대로다.
 */
class DeletedCustomContextLeavesNoWiringTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private SlVersionService versionService;
    @Autowired private AgentCustomContextService customContextService;
    @Autowired private AgentCustomContextRepository customContextRepo;
    @Autowired private CustomContextScopes scopes;
    @Autowired private ContextScopeService contextScopeService;
    @Autowired private TextStoreService textStoreService;

    private Long mainVersionId;
    private Long branchVersionId;
    private String title;

    @BeforeEach
    void setUp() {
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        Long universeId = universeIdFor(DB_CONN_ID);
        mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        title = "합계행_" + UUID.randomUUID().toString().substring(0, 6);
        // main 은 merge 로만 바뀐다 — fixture 는 저장소에 바로 적는다.
        AgentCustomContext seeded = customContextRepo.saveAndFlush(AgentCustomContext.builder()
                .versionId(mainVersionId).ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)
                .kind(AgentCustomContextKind.MEMORY).title(title)
                .status(AgentCustomContextStatus.DEACTIVE).priority(0).build());
        textStoreService.write(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, String.valueOf(seeded.getId()), "body", "본문");
        scopes.setForVersion(mainVersionId, title, new CustomContextScope(EnumSet.of(AgentType.NL2SQL),
                EnumSet.of(NodeType.SQL_AGENT)));
        branchVersionId = versionService.createBranchForUniverse(universeId, "del-" + title, "del", "tester")
                .getVersionId();
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void deletingOnABranchTakesTheItemsWiringOutOfThatBranchOnly() {
        AgentCustomContext onBranch = customContextRepo.findByVersionIdAndOwnerKeyAndTitle(
                branchVersionId, AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY, title).orElseThrow();
        assertThat(contextScopeService.scopes(ContextScopeKind.CUSTOM_CONTEXT, branchVersionId)).containsKey(title);
        assertThat(contextScopeService.names(ContextScopeKind.CUSTOM_CONTEXT_NODES, branchVersionId)).containsKey(title);

        customContextService.delete(onBranch.getId());

        assertThat(contextScopeService.scopes(ContextScopeKind.CUSTOM_CONTEXT, branchVersionId))
                .doesNotContainKey(title);
        assertThat(contextScopeService.names(ContextScopeKind.CUSTOM_CONTEXT_NODES, branchVersionId))
                .doesNotContainKey(title);
        assertThat(contextScopeService.scopes(ContextScopeKind.CUSTOM_CONTEXT, mainVersionId)).containsKey(title);
        assertThat(contextScopeService.names(ContextScopeKind.CUSTOM_CONTEXT_NODES, mainVersionId)).containsKey(title);
    }
}
