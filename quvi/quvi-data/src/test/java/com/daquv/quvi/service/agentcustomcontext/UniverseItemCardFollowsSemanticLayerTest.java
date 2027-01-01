package com.daquv.quvi.service.agentcustomcontext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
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
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.BaseSlIntegrationTest;
import com.daquv.quvi.service.sl.SlVersionService;

/**
 * Purpose: invariant — turning a universe-owned item other than Semantic Context on or off and moving where it loads,
 * from the console agent's confirmation card, is a Semantic Layer write: a Semantic Layer Editor without Universe Admin
 * does it on a Branch, a Universe Admin without the level is refused, main is not written, and the card's entry reaches
 * neither Semantic Context nor a row of another Version.
 *
 * Rule: ACC-C6, ACC-C7
 */
class UniverseItemCardFollowsSemanticLayerTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final String OWNER = AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY;
    private static final Set<NodeType> MOVED = EnumSet.of(NodeType.SCHEMA_LINKING,
            NodeType.LABEL);

    @Autowired private SlVersionService versionService;
    @Autowired private AgentCustomContextService customContextService;
    @Autowired private AgentCustomContextRepository customContextRepo;
    @Autowired private CustomContextScopes scopes;
    @Autowired private TextStoreService textStoreService;

    private Long mainVersionId;
    private Long branchVersionId;
    private String agentItem;
    private String semanticContext;

    @BeforeEach
    void setUp() {
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        Long universeId = universeIdFor(DB_CONN_ID);
        mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        agentItem = "테이블고르기_" + suffix();
        semanticContext = "합계행_" + suffix();
        seedOnMain(agentItem, EnumSet.of(NodeType.SCHEMA_LINKING));
        seedOnMain(semanticContext, EnumSet.of(NodeType.SQL_AGENT));
        branchVersionId = versionService.createBranchForUniverse(
                universeId, "cc-" + suffix(), "cc", "tester").getVersionId();
        actAs("sl_editor_" + suffix(), QuviRole.SL_EDITOR);
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void anEditorWithoutUniverseAdminTurnsAndMovesItOnABranch() {
        Long id = row(branchVersionId, agentItem).getId();

        customContextService.setUniverseItemActive(id, branchVersionId, true);
        customContextService.updateUniverseItemScope(id, branchVersionId, null, MOVED);

        AgentCustomContext after = row(branchVersionId, agentItem);
        assertThat(after.getStatus()).isEqualTo(AgentCustomContextStatus.ACTIVE);
        assertThat(scopes.of(after).nodes()).isEqualTo(MOVED);
    }

    @Test
    void aUniverseAdminWithoutTheLevelIsRefused() {
        actAs("u_admin_" + suffix(), QuviRole.UNIVERSE_ADMIN);
        Long id = row(branchVersionId, agentItem).getId();

        assertRefused(() -> customContextService.setUniverseItemActive(id, branchVersionId, true),
                ExceptionMessage.NOT_AUTHORIZED);
        assertRefused(() -> customContextService.updateUniverseItemScope(id, branchVersionId, null, MOVED),
                ExceptionMessage.NOT_AUTHORIZED);
        assertThat(row(branchVersionId, agentItem).getStatus()).isEqualTo(AgentCustomContextStatus.DEACTIVE);
    }

    @Test
    void mainIsNotWritten() {
        Long id = row(mainVersionId, agentItem).getId();

        assertRefused(() -> customContextService.setUniverseItemActive(id, mainVersionId, true),
                ExceptionMessage.MAIN_VERSION_NOT_WRITABLE);
        assertThat(row(mainVersionId, agentItem).getStatus()).isEqualTo(AgentCustomContextStatus.DEACTIVE);
    }

    @Test
    void semanticContextAndAnotherVersionsRowAreNotReached() {
        Long semantic = row(branchVersionId, semanticContext).getId();
        Long onMain = row(mainVersionId, agentItem).getId();

        assertRefused(() -> customContextService.setUniverseItemActive(semantic, branchVersionId, true),
                ExceptionMessage.INVALID_INPUT);
        assertRefused(() -> customContextService.setUniverseItemActive(onMain, branchVersionId, true),
                ExceptionMessage.NOT_FOUND);
        assertThat(row(branchVersionId, semanticContext).getStatus()).isEqualTo(AgentCustomContextStatus.DEACTIVE);
        assertThat(row(mainVersionId, agentItem).getStatus()).isEqualTo(AgentCustomContextStatus.DEACTIVE);
    }

    private static void assertRefused(Runnable call, ExceptionMessage expected) {
        assertThatThrownBy(call::run)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getExceptionMessage())
                .isEqualTo(expected);
    }

    // main 은 merge 로만 바뀐다 — fixture 는 저장소에 바로 적는다.
    private void seedOnMain(String title, Set<NodeType> nodes) {
        AgentCustomContext item = customContextRepo.saveAndFlush(AgentCustomContext.builder()
                .versionId(mainVersionId).ownerType(AgentCustomContextOwnerType.UNIVERSE).ownerKey(OWNER)
                .kind(AgentCustomContextKind.MEMORY).title(title)
                .status(AgentCustomContextStatus.DEACTIVE).priority(0).build());
        textStoreService.write(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, String.valueOf(item.getId()), "body", "본문");
        scopes.setForVersion(mainVersionId, title, new CustomContextScope(EnumSet.of(AgentType.NL2SQL), nodes));
    }

    private void actAs(String userId, QuviRole... roles) {
        User user = UserFixtures.createUser(userId);
        QuviUserDetails details = new QuviUserDetails(user, Set.of(roles));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    private AgentCustomContext row(Long versionId, String title) {
        return customContextRepo.findByVersionIdAndOwnerKeyAndTitle(versionId, OWNER, title).orElseThrow();
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 6);
    }
}
