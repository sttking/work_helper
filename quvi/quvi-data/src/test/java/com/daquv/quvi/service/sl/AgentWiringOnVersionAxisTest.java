package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.branch.SlReviewService;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.dto.context.ResponseFormatUpdateRequestDto;
import com.daquv.quvi.dto.sl.ConflictCheckResult;
import com.daquv.quvi.dto.sl.ConflictCheckResult.ConflictEntry;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.RebaseRequest;
import com.daquv.quvi.dto.sl.RebaseResult;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ResponseFormatMain;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.SlReviewFixtures;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.repository.ResponseFormatMainRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.agent.ContextScopeKind;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.agent.NodeConfigEditService;
import com.daquv.quvi.service.agent.NodeConfigResolver;
import com.daquv.quvi.service.prompt.PromptManagementService;
import com.daquv.quvi.service.prompt.PromptService;
import com.daquv.quvi.service.responseformat.ResponseFormatManagementService;
import com.daquv.quvi.service.responseformat.ResponseFormatService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 배선(node 배선·agentTypes·custom context 가 실릴 자리)은 version 의 값이다. active main 에서는
 * 못 고치고, branch 에서 고친 것은 diff 에 서며 merge 로만 main 에 오르고, revert 가 그 전 배선으로 되돌린다.
 * universal(빈 set) 로의 reset 도 같은 길을 간다 — 빈 값을 "없음" 과 같게 다루면 그 방향만 유실된다.
 *
 * <p>배선 항목도 다른 항목과 같은 merge 규칙을 탄다: PR 이 고른 항목만 main 에 오르고, 항목 되돌리기는 main 의 값으로
 * 돌아가며, 양쪽이 같은 항목을 다르게 고쳤거나 각각 다른 값으로 새로 만들었으면 conflict 이고 rebase 에서 어느 쪽을
 * 골라도 그 값이 선다. merge 는 Branch 의 값을 글자 그대로 옮긴다.
 *
 * <p>incident (2026-10-13): merge 가 diff 의 표시값을 적어 node override JSON 이 펼쳐진 모양으로 저장됐다 — 그 뒤 diff 에
 * 값은 같은데 글자만 다른 변경이 선다.
 *
 * Rule: ACC-I7b, ACC-I14, SV-I16, TUI-C14
 */
@DisplayName("배선은 version 의 값이다 — branch 에서 고치고 merge 로 main 에 오른다")
class AgentWiringOnVersionAxisTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private UserRoleRepository userRoleRepository;
    @Autowired private PromptMainRepository promptMainRepo;
    @Autowired private ResponseFormatMainRepository formatMainRepo;
    @Autowired private PromptManagementService promptManagementService;
    @Autowired private PromptService promptService;
    @Autowired private ResponseFormatManagementService formatManagementService;
    @Autowired private ResponseFormatService formatService;
    @Autowired private AgentCustomContextService customContextService;
    @Autowired private AgentCustomContextRepository customContextRepo;
    @Autowired private NodeConfigResolver nodeConfigResolver;
    @Autowired private NodeConfigEditService nodeConfigEditService;
    @Autowired private ContextScopeService contextScopeService;
    @Autowired private UserRepository userRepository;
    @Autowired private SlReviewService reviewService;

    private static final Integer DB_CONN_ID = 1;

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("node 배선: main 에서는 거절, branch 편집은 diff 에 서고 merge 뒤에 main 이 받고 revert 가 되돌린다")
    void nodeWiring_movesOnlyThroughTheBranch() {
        Long universeId = universeIdFor(DB_CONN_ID);
        Long mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        nodeConfigResolver.resolve(universeId);
        NodeConfig onMain = nodeConfigEditService.configOf(universeId, mainVersionId, NodeType.SQL_AGENT)
                .orElseThrow();
        List<String> mainTools = onMain.getToolNameList();

        assertThatThrownBy(() -> nodeConfigEditService.ensure(universeId, mainVersionId, NodeType.SQL_AGENT))
                .isInstanceOf(BusinessException.class);

        LayerVersion branch = versionService.createBranchForUniverse(universeId, "wire-" + suffix(), "w", "tester");
        NodeConfig onBranch = nodeConfigEditService
                .configOf(universeId, branch.getVersionId(), NodeType.SQL_AGENT).orElseThrow();
        onBranch.setToolNameList(List.of("OnlyThis"));
        nodeConfigEditService.save(universeId, onBranch);

        assertThat(toolsOn(universeId, mainVersionId)).as("merge 전 main 은 그대로").isEqualTo(mainTools);
        SlDiffResult diff = versionService.diffVersions(mainVersionId, branch.getVersionId());
        assertThat(diff.getEntries()).anySatisfy(e -> {
            assertThat(e.getCategory()).isEqualTo(DiffCategory.AGENT);
            assertThat(e.getName()).isEqualTo(NodeType.SQL_AGENT.name());
        });

        LayerVersion newMain = mergeService.merge("tester", branch.getVersionId());
        assertThat(toolsOn(universeId, newMain.getVersionId())).containsExactly("OnlyThis");

        LayerVersion reverted = versionService.revertMain("tester", mainVersionId);
        assertThat(toolsOn(universeId, reverted.getVersionId())).isEqualTo(mainTools);
    }

    @Test
    @DisplayName("custom context: 실릴 agent 는 main 에서 못 고치고, branch 에서 고친 값은 merge 뒤에 main 이 받는다")
    void customContextTag_movesOnlyThroughTheBranch() {
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        String title = "cc_" + suffix();
        Long universeId = universeIdFor(DB_CONN_ID);
        Long mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        AgentCustomContext onMain = customContextRepo.saveAndFlush(AgentCustomContext.builder()
                .versionId(mainVersionId).ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)
                .kind(AgentCustomContextKind.MEMORY).title(title).priority(0).build());

        assertThatThrownBy(() -> customContextService.updateScope(onMain.getId(), Set.of(AgentType.BOT),
                Set.of(NodeType.QUVI_BOT)))
                .isInstanceOf(BusinessException.class);

        LayerVersion branch = versionService.createBranchForUniverse(universeId, "cc-" + suffix(), "b", "tester");
        AgentCustomContext onBranch = customContextRepo
                .findByVersionIdAndOwnerTypeOrderByPriorityAscIdAsc(branch.getVersionId(),
                        AgentCustomContextOwnerType.UNIVERSE)
                .stream().filter(i -> title.equals(i.getTitle())).findFirst().orElseThrow();
        customContextService.updateScope(onBranch.getId(), Set.of(AgentType.BOT), Set.of(NodeType.QUVI_BOT));

        assertThat(customContextTag(mainVersionId, title)).containsExactly(AgentType.NL2SQL);
        assertThat(versionService.diffVersions(mainVersionId, branch.getVersionId()).getEntries())
                .anySatisfy(e -> assertThat(e.getCategory()).isEqualTo(DiffCategory.AGENT));

        LayerVersion newMain = mergeService.merge("tester", branch.getVersionId());
        assertThat(customContextTag(newMain.getVersionId(), title)).containsExactly(AgentType.BOT);
    }

    @Test
    @DisplayName("prompt: 이름이 키다 — branch 에서 바꾼 태그가 그 branch 의 같은 이름 전부에 걸리고 main 은 그대로다")
    void promptTag_isKeyedByNameWithinTheVersion() {
        String promptName = "prompt_" + suffix();
        Long universeId = universeIdFor(DB_CONN_ID);
        Long mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        promptMainRepo.save(PromptMain.builder().versionId(mainVersionId)
                .promptName(promptName).description("a").status(PromptStatus.ACTIVE).build());
        promptMainRepo.save(PromptMain.builder().versionId(mainVersionId)
                .promptName(promptName).description("b").status(PromptStatus.ACTIVE).build());

        Long mainPromptId = promptMainRepo
                .findByVersionIdAndPromptNameAndDescription(mainVersionId, promptName, "a").orElseThrow().getId();
        assertThatThrownBy(() -> promptManagementService.updateAgentTypesOnly(
                mainPromptId, Set.of(AgentType.ORCHESTRATOR), mainVersionId))
                .as("태그만 고치는 길도 active main 은 거절")
                .isInstanceOf(BusinessException.class);

        LayerVersion branch = versionService.createBranchForUniverse(
                universeId, "pt-prompt-" + suffix(), "retag prompt", "tester");
        PromptMain branchPrompt = promptMainRepo
                .findByVersionIdAndPromptNameAndDescription(branch.getVersionId(), promptName, "a")
                .orElseThrow();
        promptManagementService.updateAgentTypesOnly(
                branchPrompt.getId(), Set.of(AgentType.ORCHESTRATOR), branch.getVersionId());

        assertThat(promptService.findActiveByScope(branch.getVersionId()).stream()
                .filter(p -> promptName.equals(p.getPromptName()))
                .map(p -> p.getAgentTypes()))
                .hasSize(2)
                .allSatisfy(types -> assertThat(types).containsExactly(AgentType.ORCHESTRATOR));
        assertThat(promptService.findActiveByScope(mainVersionId).stream()
                .filter(p -> promptName.equals(p.getPromptName()))
                .map(p -> p.getAgentTypes()))
                .allSatisfy(types -> assertThat(types).doesNotContain(AgentType.ORCHESTRATOR));
    }

    @Test
    @DisplayName("response format: universal 로 reset 도 diff 에 서고 merge 뒤에 main 이 받는다")
    void responseFormatResetToUniversal_travelsThroughMerge() {
        String formatName = "rf_reset_" + suffix();
        Long universeId = universeIdFor(DB_CONN_ID);
        Long mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        formatMainRepo.save(ResponseFormatMain.builder().versionId(mainVersionId)
                .formatName(formatName).description("desc").schema("{\"type\":\"object\"}")
                .status(PromptStatus.ACTIVE).build());
        assertThatThrownBy(() -> formatManagementService.updateAgentTypesOnly(
                formatId(mainVersionId, formatName), Set.of(AgentType.NL2SQL), mainVersionId))
                .as("태그만 고치는 길도 active main 은 거절")
                .isInstanceOf(BusinessException.class);
        ResponseFormatUpdateRequestDto tagsOnly = new ResponseFormatUpdateRequestDto();
        tagsOnly.setAgentTypes(List.of(AgentType.NL2SQL.name()));
        assertThatThrownBy(() -> formatManagementService.updateResponseFormat(
                formatId(mainVersionId, formatName), tagsOnly, mainVersionId))
                .as("본문 없이 태그만 실린 수정도 active main 은 거절")
                .isInstanceOf(BusinessException.class);

        LayerVersion tagging = versionService.createBranchForUniverse(universeId, "rf-a-" + suffix(), "t", "tester");
        formatManagementService.updateAgentTypesOnly(formatId(tagging.getVersionId(), formatName),
                Set.of(AgentType.NL2SQL), tagging.getVersionId());
        Long tagged = mergeService.merge("tester", tagging.getVersionId()).getVersionId();
        assertThat(formatTag(tagged, formatName)).containsExactly(AgentType.NL2SQL);

        LayerVersion reset = versionService.createBranchForUniverse(universeId, "rf-b-" + suffix(), "r", "tester");
        formatManagementService.updateAgentTypesOnly(formatId(reset.getVersionId(), formatName),
                Set.of(), reset.getVersionId());
        assertThat(versionService.diffVersions(tagged, reset.getVersionId()).getEntries())
                .anySatisfy(e -> assertThat(e.getCategory()).isEqualTo(DiffCategory.AGENT));

        Long afterReset = mergeService.merge("tester", reset.getVersionId()).getVersionId();
        assertThat(formatTag(afterReset, formatName)).isEmpty();
    }

    @Test
    @DisplayName("merge 는 node override 를 Branch 에 적힌 글자 그대로 옮긴다 — diff 의 펼친 JSON 을 적지 않는다")
    void nodeOverride_mergeCarriesTheBranchsRawText() {
        Long universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");
        nodeConfigResolver.resolve(universeId);
        LayerVersion branch = versionService.createBranchForUniverse(universeId, "ov-" + suffix(), "o", "tester");
        String raw = "{\"maxIterations\":7,\"retryCount\":2}";
        NodeConfig onBranch = node(universeId, branch.getVersionId(), NodeType.SQL_AGENT);
        onBranch.setNodeOverride(raw);
        nodeConfigEditService.save(universeId, onBranch);

        LayerVersion newMain = mergeService.merge("tester", branch.getVersionId());

        assertThat(node(universeId, newMain.getVersionId(), NodeType.SQL_AGENT).getNodeOverride())
                .isEqualTo(raw);
    }

    @Test
    @DisplayName("PR 이 고른 배선 항목 하나만 main 에 오르고, 저장된 선택은 그 entryKey 로 diff 를 거른다")
    void prSelectionOfOneNode_carriesOnlyThatNode() {
        Long universeId = universeIdFor(DB_CONN_ID);
        Long mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        nodeConfigResolver.resolve(universeId);
        List<String> compactTools = toolsOn(universeId, mainVersionId, NodeType.CONTEXT_COMPACT);
        LayerVersion branch = versionService.createBranchForUniverse(universeId, "pr-" + suffix(), "p", "tester");
        setTools(universeId, branch.getVersionId(), NodeType.SQL_AGENT, List.of("Chosen"));
        setTools(universeId, branch.getVersionId(), NodeType.CONTEXT_COMPACT, List.of("NotChosen"));
        String chosen = nodeKey(mainVersionId, branch.getVersionId(), NodeType.SQL_AGENT);

        versionService.openPullRequest(branch.getVersionId(), "PR", "d", List.of(chosen));
        assertThat(versionService.checkConflicts(branch.getVersionId()).getBranchDiff().getEntries())
                .extracting(DiffEntry::getEntryKey).containsExactly(chosen);
        SlReviewFixtures.approveAsApprover(userRepository, userRoleRepository, reviewService,
                universeId, branch.getVersionId());
        LayerVersion newMain = versionService.mergePullRequest("tester", branch.getVersionId());

        assertThat(toolsOn(universeId, newMain.getVersionId(), NodeType.SQL_AGENT)).containsExactly("Chosen");
        assertThat(toolsOn(universeId, newMain.getVersionId(), NodeType.CONTEXT_COMPACT)).isEqualTo(compactTools);
    }

    @Test
    @DisplayName("배선 항목 되돌리기는 그 node 를 main 의 값으로 돌리고 diff 에서 지운다")
    void discardingANodeEdit_restoresMainsWiring() {
        Long universeId = universeIdFor(DB_CONN_ID);
        Long mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        nodeConfigResolver.resolve(universeId);
        List<String> mainTools = toolsOn(universeId, mainVersionId);
        LayerVersion branch = versionService.createBranchForUniverse(universeId, "dc-" + suffix(), "d", "tester");
        setTools(universeId, branch.getVersionId(), NodeType.SQL_AGENT, List.of("Mistake"));
        String key = nodeKey(mainVersionId, branch.getVersionId(), NodeType.SQL_AGENT);

        versionService.discardBranchChanges("tester", branch.getVersionId(), List.of(key));

        assertThat(toolsOn(universeId, branch.getVersionId())).isEqualTo(mainTools);
        assertThat(versionService.diffVersions(mainVersionId, branch.getVersionId()).getEntries())
                .noneMatch(e -> e.getCategory() == DiffCategory.AGENT);
    }

    @Test
    @DisplayName("같은 node 를 main 과 Branch 가 다르게 고치면 conflict — theirs 는 main 값을, ours 는 Branch 값을 남긴다")
    void sameNodeEditedOnBothSides_isAConflict_resolvedEitherWay() {
        Long universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");
        nodeConfigResolver.resolve(universeId);

        LayerVersion takesMain = editedOnBothSides(universeId, "FromMain", "FromBranch");
        String key = nodeKey(versionService.getMainVersionForUniverse(universeId).getVersionId(),
                takesMain.getVersionId(), NodeType.SQL_AGENT);
        ConflictCheckResult check = versionService.checkConflicts(takesMain.getVersionId());
        assertThat(check.getConflicts()).singleElement().satisfies(c -> {
            assertThat(c.getEntryKey()).isEqualTo(key);
            assertThat(c.getConflictingFields()).containsExactly("toolNames");
        });
        assertThat(versionService.rebaseBranch("tester", takesMain.getVersionId(), null).getStatus())
                .isEqualTo(RebaseResult.Status.NEEDS_RESOLUTION);
        rebase(takesMain, key, "toolNames", RebaseRequest.Choice.THEIRS);
        assertThat(toolsOn(universeId, takesMain.getVersionId())).containsExactly("FromMain");

        LayerVersion keepsBranch = editedOnBothSides(universeId, "FromMain2", "FromBranch2");
        rebase(keepsBranch, key, "toolNames", RebaseRequest.Choice.OURS);
        LayerVersion merged = mergeService.merge("tester", keepsBranch.getVersionId());
        assertThat(toolsOn(universeId, merged.getVersionId())).containsExactly("FromBranch2");
    }

    @Test
    @DisplayName("같은 배선 항목을 양쪽이 다른 값으로 새로 만들면 conflict, 같은 값이면 통과한다")
    void sameWiringAddedOnBothSides_conflictsOnlyWhenValuesDiffer() {
        Long universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");
        ContextScopeKind kind = ContextScopeKind.CUSTOM_CONTEXT_NODES;

        String differs = "memo_" + suffix();
        LayerVersion branch = addedOnBothSides(universeId, kind, differs,
                NodeType.SQL_AGENT.name(), NodeType.QUVI_BOT.name());
        ConflictEntry conflict = versionService.checkConflicts(branch.getVersionId()).getConflicts().get(0);
        assertThat(conflict.getBothAdded()).isTrue();
        assertThat(conflict.getConflictingFields()).containsExactly("nodes");
        rebase(branch, conflict.getEntryKey(), "nodes", RebaseRequest.Choice.THEIRS);
        assertThat(contextScopeService.names(kind, branch.getVersionId()).get(differs))
                .containsExactly(NodeType.SQL_AGENT.name());
        assertThat(versionService.checkConflicts(branch.getVersionId()).isHasConflicts()).isFalse();

        String same = "memo_" + suffix();
        LayerVersion agreeing = addedOnBothSides(universeId, kind, same,
                NodeType.SQL_AGENT.name(), NodeType.SQL_AGENT.name());
        assertThat(versionService.checkConflicts(agreeing.getVersionId()).isHasConflicts()).isFalse();
        LayerVersion merged = mergeService.merge("tester", agreeing.getVersionId());
        assertThat(contextScopeService.names(kind, merged.getVersionId()).get(same))
                .containsExactly(NodeType.SQL_AGENT.name());
    }

    /** 같은 main 에서 갈라진 둘 중 하나가 SQL_AGENT 의 tool 을 고쳐 먼저 merge 되고, 남은 Branch 가 같은 칸을 다르게 고친다. */
    private LayerVersion editedOnBothSides(Long universeId, String mainTool, String branchTool) {
        LayerVersion first = versionService.createBranchForUniverse(universeId, "a-" + suffix(), "a", "tester");
        LayerVersion second = versionService.createBranchForUniverse(universeId, "b-" + suffix(), "b", "tester");
        setTools(universeId, first.getVersionId(), NodeType.SQL_AGENT, List.of(mainTool));
        mergeService.merge("tester", first.getVersionId());
        setTools(universeId, second.getVersionId(), NodeType.SQL_AGENT, List.of(branchTool));
        return second;
    }

    private LayerVersion addedOnBothSides(Long universeId, ContextScopeKind kind, String name,
                                          String mainValue, String branchValue) {
        LayerVersion first = versionService.createBranchForUniverse(universeId, "a-" + suffix(), "a", "tester");
        LayerVersion second = versionService.createBranchForUniverse(universeId, "b-" + suffix(), "b", "tester");
        contextScopeService.setNames(kind, first.getVersionId(), name, List.of(mainValue));
        mergeService.merge("tester", first.getVersionId());
        contextScopeService.setNames(kind, second.getVersionId(), name, List.of(branchValue));
        return second;
    }

    private void rebase(LayerVersion branch, String entryKey, String field, RebaseRequest.Choice choice) {
        RebaseRequest.Resolution resolution = new RebaseRequest.Resolution();
        resolution.setEntryKey(entryKey);
        resolution.setField(field);
        resolution.setChoice(choice);
        assertThat(versionService.rebaseBranch("tester", branch.getVersionId(), List.of(resolution)).getStatus())
                .isEqualTo(RebaseResult.Status.APPLIED);
    }

    private String nodeKey(Long from, Long to, NodeType nodeType) {
        return versionService.diffVersions(from, to).getEntries().stream()
                .filter(e -> e.getCategory() == DiffCategory.AGENT && nodeType.name().equals(e.getName()))
                .findFirst().orElseThrow().getEntryKey();
    }

    private NodeConfig node(Long universeId, Long versionId, NodeType nodeType) {
        return nodeConfigEditService.configOf(universeId, versionId, nodeType).orElseThrow();
    }

    private void setTools(Long universeId, Long versionId, NodeType nodeType, List<String> tools) {
        NodeConfig row = node(universeId, versionId, nodeType);
        row.setToolNameList(tools);
        nodeConfigEditService.save(universeId, row);
    }

    private List<String> toolsOn(Long universeId, Long versionId, NodeType nodeType) {
        return node(universeId, versionId, nodeType).getToolNameList();
    }

    private List<String> toolsOn(Long universeId, Long versionId) {
        return toolsOn(universeId, versionId, NodeType.SQL_AGENT);
    }

    private Set<AgentType> customContextTag(Long versionId, String title) {
        return customContextService.list(versionId).stream()
                .filter(i -> title.equals(i.getTitle())).findFirst().orElseThrow().getAgentTypes();
    }

    private Long formatId(Long versionId, String formatName) {
        return formatMainRepo.findByVersionIdAndFormatNameAndStatus(versionId, formatName, PromptStatus.ACTIVE)
                .orElseThrow().getId();
    }

    private Set<AgentType> formatTag(Long versionId, String formatName) {
        return formatService.findActiveByScope(versionId).stream()
                .filter(f -> formatName.equals(f.getFormatName()))
                .findFirst().orElseThrow().getAgentTypes();
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 6);
    }
}
