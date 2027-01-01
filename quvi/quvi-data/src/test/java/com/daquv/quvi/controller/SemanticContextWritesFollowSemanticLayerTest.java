package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.agentcustomcontext.UniverseCustomContextCreateRequest;
import com.daquv.quvi.dto.sl.SemanticContextEditRequest;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScope;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScopes;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.sl.BaseSlIntegrationTest;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.SavedTextCitationWarnings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — Semantic Context 의 쓰기는 Semantic Layer 의 쓰기다. 운영자 등급이 없는 Semantic Layer Editor 가
 * Branch 에서 Semantic Context 항목을 만들고 고치고 켜고 끄고 지운다. 그 창구는 Semantic Context 가 아닌 Universe 항목에
 * 닿지 않고, sqlAgent 를 빼서 항목을 Semantic Context 밖으로 내보내지 못하고, main 을 고치지 못하며, Editor 가 아닌
 * 사람(Universe Admin 이라도)에게는 Branch 에서도 닫혀 있다.
 *
 * Rule: ACC-C6, ACC-C7
 */
class SemanticContextWritesFollowSemanticLayerTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final String OWNER = AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY;
    private static final Map<String, Boolean> ON = Map.of("active", true);

    @Autowired private SlVersionService versionService;
    @Autowired private AgentCustomContextService customContextService;
    @Autowired private AgentCustomContextRepository customContextRepo;
    @Autowired private CustomContextScopes scopes;
    @Autowired private SemanticContexts semanticContexts;
    @Autowired private TextStoreService textStoreService;

    private SemanticContextController controller;
    private Long mainVersionId;
    private Long branchVersionId;
    private String onMain;
    private String outside;

    @BeforeEach
    void setUp() {
        // 범위 축 판정은 이 주장의 것이 아니다 — 사람·version·항목 판정만 실물로 돈다.
        controller = new SemanticContextController(customContextService, mock(UniverseScopeGuard.class),
                mock(SavedTextCitationWarnings.class));
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        Long universeId = universeIdFor(DB_CONN_ID);
        mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        onMain = "합계행_" + suffix();
        outside = "테이블고르기_" + suffix();
        seedOnMain(onMain, new CustomContextScope(EnumSet.of(AgentType.NL2SQL),
                EnumSet.of(NodeType.SQL_AGENT)));
        // NL2SQL 에 실리지만 sqlAgent 에는 안 실린다 — Universe 소유여도 Semantic Context 가 아니다.
        seedOnMain(outside, new CustomContextScope(EnumSet.of(AgentType.NL2SQL),
                EnumSet.of(NodeType.SCHEMA_LINKING)));
        branchVersionId = versionService.createBranchForUniverse(
                universeId, "sc-" + suffix(), "sc", "tester").getVersionId();
        assertThat(semanticContexts.isItem(row(branchVersionId, outside))).isFalse();
        actAs("sl_editor_" + suffix(), QuviRole.SL_EDITOR);
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void anEditorWritesSemanticContextOnABranch() {
        String title = "환율기준_" + suffix();
        AgentCustomContext created = controller.create(branchVersionId, new UniverseCustomContextCreateRequest(
                AgentCustomContextKind.MEMORY, title, null, "환율은 고시 기준.", null, null, null))
                .getBody().getData().saved();
        assertThat(created.getOwnerType()).isEqualTo(AgentCustomContextOwnerType.UNIVERSE);
        assertThat(semanticContexts.isItem(row(branchVersionId, title))).isTrue();

        String renamed = title + "_v2";
        controller.update(created.getId(), branchVersionId,
                new SemanticContextEditRequest(renamed, null, "환율은 매매 기준.", null, null));
        controller.setActive(created.getId(), branchVersionId, ON);
        AgentCustomContext edited = row(branchVersionId, renamed);
        assertThat(customContextService.readBody(edited.getId())).isEqualTo("환율은 매매 기준.");
        assertThat(edited.getStatus()).isEqualTo(AgentCustomContextStatus.ACTIVE);
        assertThat(semanticContexts.isItem(edited)).isTrue();

        controller.delete(created.getId(), branchVersionId);
        assertThat(find(branchVersionId, renamed)).isEmpty();
    }

    @Test
    void aPlacementThatDropsSqlAgentIsRefused() {
        Long id = row(branchVersionId, onMain).getId();

        assertThatThrownBy(() -> controller.update(id, branchVersionId, new SemanticContextEditRequest(null, null,
                null, null, EnumSet.of(NodeType.SCHEMA_LINKING))))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("sqlAgent");
        assertThat(semanticContexts.isItem(row(branchVersionId, onMain))).isTrue();
    }

    @Test
    void anItemOutsideSemanticContextIsNotReached() {
        AgentCustomContext item = row(branchVersionId, outside);
        Long id = item.getId();

        assertThatThrownBy(() -> controller.update(id, branchVersionId,
                new SemanticContextEditRequest(null, null, "바꿈", null, null)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Semantic Context 항목이 아닙니다");
        assertThatThrownBy(() -> controller.setActive(id, branchVersionId, ON))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> controller.delete(id, branchVersionId))
                .isInstanceOf(BusinessException.class);

        AgentCustomContext after = row(branchVersionId, outside);
        assertThat(customContextService.readBody(id)).isEqualTo("본문");
        assertThat(after.getStatus()).isEqualTo(item.getStatus());
    }

    @Test
    void mainIsNotWritten() {
        Long id = row(mainVersionId, onMain).getId();

        assertMainRefused(() -> controller.create(mainVersionId, new UniverseCustomContextCreateRequest(
                AgentCustomContextKind.MEMORY, "새것_" + suffix(), null, "본문", null, null, null)));
        assertMainRefused(() -> controller.update(id, mainVersionId,
                new SemanticContextEditRequest(null, null, "바꿈", null, null)));
        assertMainRefused(() -> controller.setActive(id, mainVersionId, ON));
        assertMainRefused(() -> controller.delete(id, mainVersionId));

        assertThat(customContextService.readBody(id)).isEqualTo("본문");
    }

    @Test
    void aUniverseAdminWithoutTheEditorRoleIsRefusedOnABranch() {
        actAs("u_admin_" + suffix(), QuviRole.UNIVERSE_ADMIN);
        Long id = row(branchVersionId, onMain).getId();

        assertThatThrownBy(() -> controller.update(id, branchVersionId,
                new SemanticContextEditRequest(null, null, "바꿈", null, null)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getExceptionMessage())
                .isEqualTo(ExceptionMessage.NOT_AUTHORIZED);
        assertThat(customContextService.readBody(id)).isEqualTo("본문");
    }

    private void assertMainRefused(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getExceptionMessage())
                .isEqualTo(ExceptionMessage.MAIN_VERSION_NOT_WRITABLE);
    }

    // main 은 merge 로만 바뀐다 — fixture 는 저장소에 바로 적는다.
    private void seedOnMain(String title, CustomContextScope scope) {
        AgentCustomContext item = customContextRepo.saveAndFlush(AgentCustomContext.builder()
                .versionId(mainVersionId).ownerType(AgentCustomContextOwnerType.UNIVERSE).ownerKey(OWNER)
                .kind(AgentCustomContextKind.MEMORY).title(title)
                .status(AgentCustomContextStatus.DEACTIVE).priority(0).build());
        textStoreService.write(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, String.valueOf(item.getId()), "body", "본문");
        scopes.setForVersion(mainVersionId, title, scope);
    }

    private void actAs(String userId, QuviRole... roles) {
        User user = UserFixtures.createUser(userId);
        QuviUserDetails details = new QuviUserDetails(user, Set.of(roles));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    private AgentCustomContext row(Long versionId, String title) {
        return find(versionId, title).orElseThrow();
    }

    private Optional<AgentCustomContext> find(Long versionId, String title) {
        return customContextRepo.findByVersionIdAndOwnerKeyAndTitle(versionId, OWNER, title);
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 6);
    }
}
