package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agent.ContextScopeKind;
import com.daquv.quvi.service.agent.ContextScopeService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Purpose: invariant — custom context 의 이름을 바꾸면 이름에 매달린 agentTypes 가 새 이름으로 옮겨 가고 켜짐
 * 상태·본문·적용 조건은 그대로이며, merge 뒤 main 에는 새 이름 하나만 남는다 — 대소문자만 바꾼 이름도. 같은 소유자
 * 안에서 겹치는 이름과 제품 skill 의 이름으로는 바꿀 수 없다.
 *
 * Rule: ACC-C3
 */
@DisplayName("custom context 이름 바꾸기 — key 가 함께 옮겨 간다")
class CustomContextRenameTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final String OWNER = AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY;

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private SlVersionDiffService diffService;
    @Autowired private AgentCustomContextService customContextService;
    @Autowired private AgentCustomContextRepository customContextRepo;
    @Autowired private TextStoreService textStoreService;
    @Autowired private ContextScopeService contextScopeService;

    private Long mainVersionId;
    private Long branchVersionId;
    private String title;

    @BeforeEach
    void setUp() {
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        Long universeId = universeIdFor(DB_CONN_ID);
        mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        title = "합계행_Total_" + suffix();
        AgentCustomContext onMain = customContextRepo.saveAndFlush(AgentCustomContext.builder()
                .versionId(mainVersionId).ownerType(AgentCustomContextOwnerType.UNIVERSE).ownerKey(OWNER)
                .kind(AgentCustomContextKind.SKILL).title(title).description("합계를 묻는 질문일 때")
                .status(AgentCustomContextStatus.ACTIVE).priority(0).build());
        textStoreService.write(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, String.valueOf(onMain.getId()),
                "body", "합계 행을 맨 아래에 붙여줘.");
        // main 의 배선은 merge 로만 바뀐다 — fixture 는 저장소에 바로 적는다.
        contextScopeService.set(ContextScopeKind.CUSTOM_CONTEXT, mainVersionId, title, Set.of(AgentType.BOT));
        branchVersionId = versionService.createBranchForUniverse(
                universeId, "rename-" + suffix(), "rename", "tester").getVersionId();
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("바꾼 이름이 pipelineTypes·켜짐·본문을 이어받고, merge 뒤 main 에는 새 이름만 남는다")
    void renameCarriesKeyedValuesThroughMerge() {
        String renamed = "합계·소계_" + suffix();
        AgentCustomContext onBranch = row(branchVersionId, title).orElseThrow();

        customContextService.updateContentTrusted(onBranch.getId(), renamed,
                "합계 행을 맨 아래에 붙여줘.", "합계를 묻는 질문일 때");

        assertThat(tag(branchVersionId, renamed)).containsExactly(AgentType.BOT);
        // main 은 자기 version 의 값을 따로 들어 merge 전까지 옛 이름으로 읽는다.
        assertThat(tag(mainVersionId, title)).containsExactly(AgentType.BOT);

        LayerVersion newMain = mergeService.merge("tester", branchVersionId);

        assertThat(row(newMain.getVersionId(), title)).isEmpty();
        AgentCustomContext merged = row(newMain.getVersionId(), renamed).orElseThrow();
        assertThat(merged.getStatus()).isEqualTo(AgentCustomContextStatus.ACTIVE);
        assertThat(merged.getDescription()).isEqualTo("합계를 묻는 질문일 때");
        assertThat(customContextService.readBody(merged.getId())).isEqualTo("합계 행을 맨 아래에 붙여줘.");
        assertThat(tag(newMain.getVersionId(), renamed)).containsExactly(AgentType.BOT);
    }

    @Test
    @DisplayName("대소문자만 바꾼 이름도 merge 뒤 main 에 새 이름으로 남는다 — 옛 이름의 삭제가 새 이름의 추가보다 먼저 적용된다")
    void caseOnlyRenameSurvivesMerge() {
        String renamed = title.toLowerCase(Locale.ROOT);
        AgentCustomContext onBranch = row(branchVersionId, title).orElseThrow();

        customContextService.updateContentTrusted(onBranch.getId(), renamed,
                "합계 행을 맨 아래에 붙여줘.", "합계를 묻는 질문일 때");

        // 대소문자를 무시하는 collation 에서는 새 이름으로 찾아도 옛 행이 잡힌다 — 추가가 먼저 적용되면 뒤의 삭제가 그 행을
        // 지운다. H2 는 대소문자를 가려 merge 결과로는 드러나지 않으니 적용 순서를 직접 본다.
        List<DiffEntry> addFirst = diffService.diffVersions(mainVersionId, branchVersionId).getEntries().stream()
                .sorted(Comparator.comparing((DiffEntry e) -> e.getStatus() != DiffStatus.ADDED))
                .toList();
        assertThat(SlVersionDiffApplyService.inApplyOrder(addFirst).stream()
                .filter(e -> e.getCategory() == DiffCategory.CUSTOM_CONTEXT))
                .extracting(DiffEntry::getStatus, DiffEntry::getName)
                .containsExactly(tuple(DiffStatus.DELETED, title), tuple(DiffStatus.ADDED, renamed));

        LayerVersion newMain = mergeService.merge("tester", branchVersionId);

        assertThat(row(newMain.getVersionId(), title)).isEmpty();
        AgentCustomContext merged = row(newMain.getVersionId(), renamed).orElseThrow();
        assertThat(customContextService.readBody(merged.getId())).isEqualTo("합계 행을 맨 아래에 붙여줘.");
        assertThat(tag(newMain.getVersionId(), renamed)).containsExactly(AgentType.BOT);
    }

    @Test
    @DisplayName("같은 소유자에 이미 있는 이름으로는 바꾸지 않는다")
    void nameTakenByTheSameOwnerIsRejected() {
        String other = "숫자표기_" + suffix();
        customContextService.createUniverseForConsoleTrusted(AgentCustomContextKind.SKILL, other,
                "숫자를 묻는 질문일 때", "천 단위로 끊어줘.", branchVersionId, null,
                Set.of(NodeType.SQL_AGENT), "tester");
        AgentCustomContext onBranch = row(branchVersionId, title).orElseThrow();

        assertThatThrownBy(() -> customContextService.updateContentTrusted(onBranch.getId(), other,
                "합계 행을 맨 아래에 붙여줘.", "합계를 묻는 질문일 때"))
                .isInstanceOf(BusinessException.class);
        assertThat(row(branchVersionId, title)).isPresent();
    }

    @Test
    @DisplayName("skill 은 제품 skill 의 이름으로 바꾸지 않는다 — 겹친 custom skill 은 실리지 않는다")
    void productSkillNameIsRejected() {
        AgentCustomContext onBranch = row(branchVersionId, title).orElseThrow();

        assertThatThrownBy(() -> customContextService.updateContentTrusted(onBranch.getId(), "Gold SQL 작성",
                "합계 행을 맨 아래에 붙여줘.", "합계를 묻는 질문일 때"))
                .isInstanceOf(BusinessException.class);
        assertThat(row(branchVersionId, title)).isPresent();
    }

    private Optional<AgentCustomContext> row(Long versionId, String name) {
        return customContextRepo.findByVersionIdAndOwnerKeyAndTitle(versionId, OWNER, name);
    }

    private Set<AgentType> tag(Long versionId, String name) {
        return customContextService.list(versionId).stream()
                .filter(i -> name.equals(i.getTitle())).findFirst().orElseThrow().getAgentTypes();
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 6);
    }
}
