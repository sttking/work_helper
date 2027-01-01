package com.daquv.quvi.config.bootstrap;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.dto.context.PromptCreateRequestDto;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.dto.context.ToolUpdateRequestDto;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ResponseFormatMain;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.service.event.SemanticCacheEvents;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.repository.ResponseFormatMainRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.prompt.PromptManagementService;
import com.daquv.quvi.service.prompt.PromptContentHelper;
import com.daquv.quvi.service.tool.ToolManagementService;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.branch.PrSelectionMatcher;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.SlVersionService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import com.daquv.quvi.fixture.TestDatabases;

/**
 * Purpose: invariant — 기동은 제품 소유 context 를 각 Universe 의 main 과 살아 있는 Branch 에서 표준값으로 맞추고,
 * 운영자 행은 건드리지 않는다:
 * <ul>
 *   <li>manifest 의 모든 행이 있고, 다시 돌려도 늘지 않는다. 케이스만 다른 도구 이름은 같은 행이다.</li>
 *   <li>표준 도구를 운영자가 고쳐 두었으면 새 main 커밋에서 표준값으로 되돌리고, 직전 커밋에는 그 값이 남는다.</li>
 *   <li>옛 description 의 표준 prompt 는 아무도 안 고쳤을 때만 {@code seed} 이름으로 옮기고 node 도 따라 옮긴다.
 *       고친 행은 운영자 행으로 남고 node 는 계속 그것을 가리킨다.</li>
 *   <li>Branch 의 제품 소유 행은 fork 지점과 비교하지 않고 표준값으로 맞춘다. 옛 표준 prompt 를 고쳐 둔 Branch 가
 *       있으면 옮기기를 미루고, 그 Branch 가 사라진 뒤의 기동이 옮긴다.</li>
 *   <li>옛 이름({@code formerNames})의 도구 행은 지금 이름으로 바뀌고 node 배선도 따라 바뀐다. 그 옛 이름에서 갈라져 나온
 *       도구({@code splitFrom})는 옛 이름이 붙어 있던 node 에 함께 붙는다.</li>
 *   <li>하나({@code seed})였다가 system·user 로 나뉜 표준 prompt({@code splitFrom})를 가리키던 node 는 둘로 옮긴다.</li>
 *   <li>실행할 코드가 없는 도구 행과 manifest 에서 빠진 {@code seed} 이름의 prompt 는 내리고, 그 도구를 node 배선에서
 *       뗀다. node 에 붙은 다른 이름(MCP 도구 등)은 그대로다.</li>
 *   <li>꺼진 표준 도구·{@code seed} prompt·response format 행은 없는 행으로 보고 넣는다(그 행을 재사용) — 꺼진 채 남지 않는다.
 *       빠진 표준값의 수도 그 행을 빠진 것으로 센다. 꺼진 옛 이름의 표준 prompt 도 그 자리를 채우지 않는다.</li>
 *   <li>표준값과 맞추기 코드가 같은 재기동은(이미지를 다시 빌드했어도) 지난 기동 뒤 main 도 살아 있는 Branch 도
 *       그대로인 Universe 를 다시 맞추지 않고, Branch 가 생기면 다시 맞춘다. 건너뛰어도 Branch 의 실행할 코드가 없는 도구 행은 그 기동이 내린다.</li>
 *   <li>기동 맞추기는 해체 중인 Universe 에 쓰지 않는다 — main 도 옮기지 않고 Branch 도 고치지 않는다.</li>
 *   <li>소유자 공간(custom context)에는 아무것도 심지 않는다.</li>
 *   <li>운영자의 편집 표면은 제품 소유 행을 만들거나 고치지 못한다 — {@code seed} 로 시작하는 description 은
 *       대소문자와 무관하게 예약어다. 같은 이름의 운영자 prompt 는 만들 수 있다.</li>
 * </ul>
 */
/*
 * 이 클래스만 <b>자기 데이터베이스</b>를 쓴다. seed 를 켜는 property 때문에 별도 Spring 컨텍스트가
 * 뜨는데, 기본 URL 을 그대로 쓰면 다른 컨텍스트와 같은 in-memory DB 를 공유한다. 그 조합에서
 * ddl-auto=create-drop 이 뒤에 뜨는 컨텍스트마다 스키마와 시퀀스를 초기화하는 반면 먼저 뜬 컨텍스트의
 * Hibernate 시퀀스 할당기는 옛 블록을 그대로 들고 있어, 시드가 채운 id 를 다른 테스트가 다시 발급받아
 * PK 충돌로 죽는다(실제로 quvi_tool_main id 11·12 에서 터졌다). 원인이 이 클래스가 <b>커밋된 시드
 * 행을 공유 DB 에 남기는 것</b>이므로 DB 를 갈라 끊는다.
 *
 * Rule: ACC-C8, CTX-A1, CTX-A2, CTX-A3, CTX-A5, CTX-A8, CTX-A9, CTX-A11, CTX-C1, CTX-C2, CTX-C3, CTX-C4, CTX-C7, CTX-I1, CTX-I5, CTX-I9, SV-C6, UNI-I12
 */
@TestPropertySource(properties = {
        TestDatabases.OWN + "seed-loader" + TestDatabases.OPTIONS
})
@RecordApplicationEvents
class SeedLoaderTest extends BaseUniverseIntegrationTest {

    @Autowired private PromptMainRepository promptMainRepository;
    @Autowired private ToolMainRepository toolMainRepository;
    @Autowired private ResponseFormatMainRepository responseFormatMainRepository;
    @Autowired private PromptContentHelper promptContentHelper;
    @Autowired private AgentCustomContextRepository agentCustomContextRepository;
    @Autowired private NodeConfigRepository nodeConfigRepository;
    @Autowired private SeedLoader seedLoader;
    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private SlVersionQueryService versionQueryService;
    @Autowired private PromptManagementService promptManagementService;
    @Autowired private ToolManagementService toolManagementService;
    @Autowired private ApplicationEvents events;
    @Autowired private UniverseRepository universeRepository;

    private static final Integer DB_CONN_ID = 1;
    private static final String SQL_AGENT = "sql_agent";

    /**
     * seed 는 Universe 의 한 version 에 심는다. 부팅 시점에는 이 테스트의 Universe 가
     * 아직 없으므로 {@code run()} 이 아무것도 안 하고, 여기서 커밋 하나를 만들어 직접 채운다.
     */
    private Long universeId;
    private Long versionId;

    @BeforeEach
    void seedIntoFreshVersion() {
        universeId = universeIdFor(DB_CONN_ID);
        versionId = versionService.createVersionForUniverse(universeId, "seed test").getVersionId();
        seedLoader.seedInto(versionId);
    }

    @Test
    @DisplayName("manifest 의 prompt·tool·response format 이 전부 심긴다 — prompt 는 예약어 description 으로")
    void seedsEveryManifestRow() {
        PromptMain schemaLinking = promptMainRepository
                .findByVersionIdAndPromptNameAndDescriptionAndStatus(
                        versionId, "schema_linking", SeedOwnership.USER, PromptStatus.ACTIVE)
                .orElse(null);
        assertThat(schemaLinking).as("schema_linking/seed - user 시드 누락").isNotNull();
        assertThat(promptContentHelper.read(schemaLinking.getId())).isNotBlank();
        assertThat(promptMainRepository.findByVersionId(versionId))
                .allSatisfy(p -> assertThat(SeedOwnership.isReserved(p.getDescription())).isTrue());

        assertThat(toolMainRepository.findByVersionIdAndToolNameAndStatus(
                versionId, "GetTableSchema", PromptStatus.ACTIVE)).isPresent();
        assertThat(responseFormatMainRepository.findByVersionIdAndFormatNameAndStatus(
                versionId, "metadata_label", PromptStatus.ACTIVE)).isPresent();
    }

    @Test
    @DisplayName("custom context는 심지 않는다 — 소유자 공간은 비어서 시작한다")
    void seedDoesNotTouchOwnerSpace() {
        seedLoader.seedInto(versionId);

        assertThat(agentCustomContextRepository.count()).as("제품이 소유자 공간에 심었다").isZero();
    }

    @Test
    @DisplayName("다시 돌려도 행이 늘지 않고, 바꿀 것이 없으면 main 커밋도 만들지 않는다")
    void rerunAddsNothingAndCommitsNothing() {
        long prompts = promptMainRepository.count();
        long tools = toolMainRepository.count();
        long formats = responseFormatMainRepository.count();

        seedLoader.seedUniverse(universeId);

        assertThat(mainVersionId()).isEqualTo(versionId);
        assertThat(promptMainRepository.count()).isEqualTo(prompts);
        assertThat(toolMainRepository.count()).isEqualTo(tools);
        assertThat(responseFormatMainRepository.count()).isEqualTo(formats);
    }

    @Test
    @DisplayName("케이스만 다른 기존 도구 행이 있으면 새 행을 심지 않는다")
    void toolWhoseNameDiffersOnlyByCaseIsTheSameRow() {
        ToolMain seeded = toolMainRepository.findByVersionIdAndToolName(versionId, "EditTable").orElseThrow();
        toolMainRepository.delete(seeded);
        toolMainRepository.save(ToolMain.builder()
                .versionId(versionId)
                .toolName("editTable")           // 개명 전 이름으로 남은 배포를 흉내낸다
                .description("옛 설명")
                .parameters(seeded.getParameters())
                .status(PromptStatus.ACTIVE)
                .build());

        seedLoader.seedUniverse(universeId);

        assertThat(toolMainRepository.findByVersionId(mainVersionId()).stream()
                .filter(t -> "editTable".equalsIgnoreCase(t.getToolName())))
                .singleElement()
                .satisfies(t -> {
                    assertThat(t.getToolName()).as("node 가 가리키는 철자는 그대로").isEqualTo("editTable");
                    assertThat(t.getDescription()).isEqualTo(seeded.getDescription());
                });
    }

    @Test
    @DisplayName("운영자가 고친 표준 도구는 새 main 커밋에서 표준값으로 돌아가고, 직전 커밋에 그 값이 남는다")
    void editedProductToolIsResetOnANewMainCommit() {
        ToolMain row = toolMainRepository.findByVersionIdAndToolName(versionId, "GetTableSchema").orElseThrow();
        String stock = row.getDescription();
        row.setDescription("운영자가 고친 설명");
        toolMainRepository.save(row);

        seedLoader.seedUniverse(universeId);

        Long newMain = mainVersionId();
        assertThat(newMain).isNotEqualTo(versionId);
        assertThat(toolMainRepository.findByVersionIdAndToolName(newMain, "GetTableSchema").orElseThrow()
                .getDescription()).isEqualTo(stock);
        assertThat(toolMainRepository.findByVersionIdAndToolName(versionId, "GetTableSchema").orElseThrow()
                .getDescription()).isEqualTo("운영자가 고친 설명");
    }

    @Test
    @DisplayName("옛 이름의 표준 prompt 를 아무도 안 고쳤으면 seed 이름으로 옮기고 node 도 따라 옮긴다")
    void untouchedLegacyPromptMovesToTheReservedName() {
        Long legacyId = replaceSeedWithLegacy(versionId, legacyStock("sql_agent.system.prompt"));
        NodeConfig node = wireSqlAgent("system");

        seedLoader.seedUniverse(universeId);

        Long main = mainVersionId();
        assertThat(promptMainRepository.findByVersionIdAndPromptNameAndDescription(main, SQL_AGENT, "system"))
                .isEmpty();
        assertThat(promptMainRepository.findByVersionIdAndPromptNameAndDescription(
                main, SQL_AGENT, SeedOwnership.SYSTEM)).isPresent();
        assertThat(nodeOnMain().getSystemPromptDescription())
                .isEqualTo(SeedOwnership.SYSTEM);
        assertThat(promptMainRepository.findById(legacyId).orElseThrow().getDescription())
                .as("직전 커밋의 행은 그대로").isEqualTo("system");
    }

    @Test
    @DisplayName("옛 이름의 표준 prompt 를 운영자가 고쳤으면 운영자 행으로 남고 node 도 그대로다")
    void editedLegacyPromptStaysTheOperators() {
        replaceSeedWithLegacy(versionId, "이 배포만의 지시");
        NodeConfig node = wireSqlAgent("system");

        seedLoader.seedUniverse(universeId);

        Long main = mainVersionId();
        PromptMain kept = promptMainRepository
                .findByVersionIdAndPromptNameAndDescription(main, SQL_AGENT, "system").orElseThrow();
        assertThat(promptContentHelper.read(kept.getId())).isEqualTo("이 배포만의 지시");
        assertThat(promptMainRepository.findByVersionIdAndPromptNameAndDescription(
                main, SQL_AGENT, SeedOwnership.SYSTEM)).as("표준값은 따로 선다").isPresent();
        assertThat(nodeOnMain().getSystemPromptDescription())
                .isEqualTo("system");
    }

    @Test
    @DisplayName("incident 10/19 core: Branch 의 표준 도구는 fork 지점과 달라도 표준값으로 맞춘다 — 지난 기동이 맞춘 값을"
            + " Branch 의 편집으로 보아 기동마다 경고만 수천 줄 남기고 다음 표준값을 주지 않았다")
    void branchToolDifferingFromForkPointStillGetsStandard() {
        ToolMain onMain = toolMainRepository.findByVersionIdAndToolName(versionId, "ExecuteSql").orElseThrow();
        String stock = onMain.getDescription();
        Long branch = versionService.createBranchForUniverse(universeId, "seed-branch", "t", "tester")
                .getVersionId();
        // 지난 기동이 그때의 표준값으로 맞춰 둔 Branch 행 — fork 지점과도 지금 표준값과도 다르다.
        ToolMain previous = toolMainRepository.findByVersionIdAndToolName(branch, "ExecuteSql").orElseThrow();
        previous.setDescription("지난 릴리스 표준값");
        toolMainRepository.save(previous);

        seedLoader.seedUniverse(universeId);

        assertThat(toolMainRepository.findByVersionIdAndToolName(branch, "ExecuteSql").orElseThrow()
                .getDescription()).isEqualTo(stock);
    }

    @Test
    @DisplayName("incident 10/20 core: 기동 전에 만든 Branch 의 merge diff 에 기동이 맞춘 표준값이 Branch 의 변경으로 실렸다 —"
            + " Branch 가 낀 diff 는 제품 소유 행을 싣지 않고, main 커밋끼리의 diff 는 싣는다")
    void branchDiffLeavesOutWhatTheBootAligned() {
        // fork 지점은 옛 릴리스의 표준값을 든 main 이다.
        ToolMain onMain = toolMainRepository.findByVersionIdAndToolName(versionId, "ExecuteSql").orElseThrow();
        onMain.setDescription("옛 릴리스 표준값");
        toolMainRepository.save(onMain);
        PromptMain seedPrompt = promptMainRepository.findByVersionIdAndPromptNameAndDescription(
                versionId, SQL_AGENT, SeedOwnership.SYSTEM).orElseThrow();
        promptContentHelper.write(seedPrompt.getId(), "옛 릴리스 표준 지시");
        Long branch = versionService.createBranchForUniverse(universeId, "before-boot", "t", "tester")
                .getVersionId();
        PromptMain mine = promptMainRepository.save(PromptMain.builder().versionId(branch)
                .promptName(SQL_AGENT).description("이 배포").status(PromptStatus.ACTIVE).build());
        promptContentHelper.write(mine.getId(), "Branch 에서 쓴 지시");

        seedLoader.seedUniverse(universeId);

        List<SlDiffResult.DiffEntry> onBranch = versionService.checkConflicts(branch).getBranchDiff().getEntries();
        assertThat(onBranch).extracting(SlDiffResult.DiffEntry::getName, SlDiffResult.DiffEntry::getDescription)
                .containsExactly(tuple(SQL_AGENT, "이 배포"));
        assertThat(versionService.diffVersions(versionId, mainVersionId()).getEntries())
                .extracting(SlDiffResult.DiffEntry::getName)
                .as("이력은 그 기동이 바꾼 표준값을 보인다").contains("ExecuteSql", SQL_AGENT);

        // 이 diff 가 서기 전에 열린 PR 은 표준값 항목을 선택에 들고 있다 — 거부하지 않고 건너뛴다.
        mergeService.partialMerge("tester", branch,
                PrSelectionMatcher.ofPlainKeys(List.of("tool:ExecuteSql", onBranch.get(0).getEntryKey())));

        Long merged = mainVersionId();
        assertThat(promptMainRepository.findByVersionIdAndPromptNameAndDescription(merged, SQL_AGENT, "이 배포"))
                .isPresent();
        assertThat(toolMainRepository.findByVersionIdAndToolName(merged, "ExecuteSql").orElseThrow()
                .getDescription()).isNotEqualTo("옛 릴리스 표준값");
    }

    @Test
    @DisplayName("기동이 Branch 에서 seed 이름으로 옮긴 옛 표준 prompt 는 Branch 의 삭제로 보이지 않는다 — 보이면 PR 에 고를 수 있고,"
            + " 되돌리면 옛 행이 표준값 옆에 되살아난다")
    void legacyPromptMovedOnBranchIsNotTheBranchsDeletion() {
        replaceSeedWithLegacy(versionId, legacyStock("sql_agent.system.prompt"));
        Long branch = versionService.createBranchForUniverse(universeId, "legacy-move", "t", "tester")
                .getVersionId();

        seedLoader.seedUniverse(universeId);

        assertThat(promptMainRepository.findByVersionIdAndPromptNameAndDescription(branch, SQL_AGENT, "system"))
                .as("Branch 에서도 옮겼다").isEmpty();
        SlDiffResult onBranch = versionService.checkConflicts(branch).getBranchDiff();
        assertThat(onBranch.getEntries())
                .extracting(SlDiffResult.DiffEntry::getName, SlDiffResult.DiffEntry::getDescription)
                .doesNotContain(tuple(SQL_AGENT, "system"), tuple(SQL_AGENT, SeedOwnership.SYSTEM));
        assertThat(versionService.diffVersions(versionId, mainVersionId()).getEntries())
                .extracting(SlDiffResult.DiffEntry::getName, SlDiffResult.DiffEntry::getDescription)
                .as("이력은 그 옮기기를 보인다").contains(tuple(SQL_AGENT, "system"));
    }

    @Test
    @DisplayName("옛 표준 prompt 를 고쳐 둔 Branch 가 있으면 그 이름은 옮기지 않는다 — 옮기면 그 편집이 실행에서 빠진다")
    void branchEditToALegacyPromptHoldsTheMove() {
        replaceSeedWithLegacy(versionId, legacyStock("sql_agent.system.prompt"));
        NodeConfig node = wireSqlAgent("system");
        Long branch = versionService.createBranchForUniverse(universeId, "legacy-edit", "t", "tester")
                .getVersionId();
        PromptMain onBranch = promptMainRepository
                .findByVersionIdAndPromptNameAndDescription(branch, SQL_AGENT, "system").orElseThrow();
        promptContentHelper.write(onBranch.getId(), "Branch 에서 고친 지시");

        seedLoader.seedUniverse(universeId);

        assertThat(promptMainRepository.findByVersionIdAndPromptNameAndDescription(
                mainVersionId(), SQL_AGENT, "system")).isPresent();
        assertThat(nodeOnMain().getSystemPromptDescription())
                .isEqualTo("system");
        assertThat(promptContentHelper.read(onBranch.getId())).isEqualTo("Branch 에서 고친 지시");
    }

    @Test
    @DisplayName("Branch 때문에 미룬 옮기기는 그 Branch 가 사라진 뒤의 기동이 한다 — 미루는 동안 seed 이름 행이 따로 서도 영영"
            + " 미루지 않는다")
    void heldMoveHappensOnceTheBranchIsGone() {
        replaceSeedWithLegacy(versionId, legacyStock("sql_agent.system.prompt"));
        wireSqlAgent("system");
        Long branch = versionService.createBranchForUniverse(universeId, "legacy-hold", "t", "tester")
                .getVersionId();
        PromptMain onBranch = promptMainRepository
                .findByVersionIdAndPromptNameAndDescription(branch, SQL_AGENT, "system").orElseThrow();
        promptContentHelper.write(onBranch.getId(), "Branch 에서 고친 지시");
        seedLoader.seedUniverse(universeId);
        assertThat(promptMainRepository.findByVersionIdAndPromptNameAndDescription(
                mainVersionId(), SQL_AGENT, SeedOwnership.SYSTEM)).as("미루는 동안에도 표준값은 선다").isPresent();

        versionService.closeBranch(branch, "tester");
        seedLoader.seedUniverse(universeId);

        Long main = mainVersionId();
        assertThat(promptMainRepository.findByVersionIdAndPromptNameAndDescription(main, SQL_AGENT, "system")
                .filter(PromptMain::isActive)).isEmpty();
        assertThat(nodeOnMain().getSystemPromptDescription()).isEqualTo(SeedOwnership.SYSTEM);
    }

    @Test
    @DisplayName("실행할 코드가 없는 도구와 manifest 에서 빠진 seed prompt 는 내리고, 그 도구를 node 에서 뗀다")
    void retiredToolsAndPromptsAreTakenDown() {
        ToolMain ghost = toolMainRepository.save(ToolMain.builder().versionId(versionId).toolName("DeleteDigest")
                .description("은퇴한 도구").parameters("{}").status(PromptStatus.ACTIVE).build());
        PromptMain stale = promptMainRepository.save(PromptMain.builder().versionId(versionId)
                .promptName(SQL_AGENT).description("seed - analyze.system").status(PromptStatus.ACTIVE).build());
        promptContentHelper.write(stale.getId(), "빠진 표준 지시");
        NodeConfig node = wireSqlAgent(SeedOwnership.SYSTEM);
        node.setToolNameList(List.of("GetTableSchema", "DeleteDigest", "remote__search"));
        nodeConfigRepository.save(node);

        seedLoader.seedUniverse(universeId);

        Long main = mainVersionId();
        assertThat(toolMainRepository.findByVersionIdAndToolName(main, "DeleteDigest").orElseThrow().isActive())
                .isFalse();
        assertThat(promptMainRepository.findByVersionIdAndPromptNameAndDescription(
                main, SQL_AGENT, "seed - analyze.system").orElseThrow().isActive()).isFalse();
        assertThat(nodeOnMain().getToolNameList())
                .containsExactly("GetTableSchema", "remote__search");
        assertThat(toolMainRepository.findById(ghost.getId()).orElseThrow().isActive())
                .as("직전 커밋의 행은 그대로").isTrue();
    }

    @Test
    @DisplayName("꺼진 표준 도구·seed prompt·response format 은 없는 행으로 보고 main 의 새 커밋과 Branch 에 넣는다")
    void disabledStandardRowsCountAsMissing() {
        // 표준값에서 빠졌던 릴리스의 기동이 내렸거나 편집 막기 이전에 지운 상태 — Branch 는 그 전에 만들어 같은 행을 끈 채 들고 있다.
        Long branch = versionService.createBranchForUniverse(universeId, "disabled", "t", "tester").getVersionId();
        Long tool = null;
        for (Long version : List.of(versionId, branch)) {
            ToolMain t = toolMainRepository.findByVersionIdAndToolName(version, "GetTableSchema").orElseThrow();
            t.deactivate();
            toolMainRepository.save(t);
            if (version.equals(versionId)) tool = t.getId();
            PromptMain p = promptMainRepository
                    .findByVersionIdAndPromptNameAndDescription(version, SQL_AGENT, SeedOwnership.SYSTEM).orElseThrow();
            p.deactivate();
            promptMainRepository.save(p);
            ResponseFormatMain f = responseFormatMainRepository
                    .findByVersionIdAndFormatName(version, "metadata_label").orElseThrow();
            f.deactivate();
            responseFormatMainRepository.save(f);
        }
        assertThat(seedLoader.countMissingForUniverse(universeId)).as("빠진 표준값의 수").isEqualTo(3);

        seedLoader.seedUniverse(universeId);

        Long main = mainVersionId();
        assertThat(main).as("넣기는 main 의 새 커밋에서").isNotEqualTo(versionId);
        for (Long version : List.of(main, branch)) {
            assertThat(toolMainRepository.findByVersionIdAndToolName(version, "GetTableSchema").orElseThrow()
                    .isActive()).as("version %d tool", version).isTrue();
            PromptMain inserted = promptMainRepository
                    .findByVersionIdAndPromptNameAndDescription(version, SQL_AGENT, SeedOwnership.SYSTEM)
                    .orElseThrow();
            assertThat(inserted.isActive()).as("version %d prompt", version).isTrue();
            assertThat(promptContentHelper.read(inserted.getId())).isNotBlank();
            assertThat(responseFormatMainRepository.findByVersionIdAndFormatName(version, "metadata_label")
                    .orElseThrow().isActive()).as("version %d response format", version).isTrue();
        }
        assertThat(toolMainRepository.findById(tool).orElseThrow().isActive())
                .as("직전 커밋의 행은 그대로").isFalse();
        assertThat(seedLoader.countMissingForUniverse(universeId)).isZero();
    }

    @Test
    @DisplayName("꺼진 옛 이름의 표준 prompt 는 빠진 표준값의 자리를 채우지 않는다")
    void disabledLegacyPromptCountsAsMissing() {
        Long legacyId = replaceSeedWithLegacy(versionId, legacyStock("sql_agent.system.prompt"));
        assertThat(seedLoader.countMissingForUniverse(universeId)).as("켜진 옛 이름은 빠진 것이 아니다").isZero();

        PromptMain legacy = promptMainRepository.findById(legacyId).orElseThrow();
        legacy.deactivate();
        promptMainRepository.save(legacy);

        assertThat(seedLoader.countMissingForUniverse(universeId)).isEqualTo(1);
    }

    @Test
    @DisplayName("하나(seed)였다가 system·user 로 나뉜 표준 prompt 를 가리키던 node 는 둘로 옮긴다 — 운영자가 고른 system 은 둔다")
    void nodesOnASplitPromptMoveToBothHalves() {
        PromptMain single = promptMainRepository.save(PromptMain.builder().versionId(versionId)
                .promptName("schema_linking").description(SeedOwnership.SINGLE).status(PromptStatus.ACTIVE).build());
        promptContentHelper.write(single.getId(), "# 역할\n나누기 전의 한 prompt\n{table_list}\n{user_question}");
        nodeConfigRepository.save(NodeConfig.builder().universeId(universeId).versionId(versionId)
                .nodeType(NodeType.SCHEMA_LINKING).contextName("schema_linking")
                .userPromptDescription(SeedOwnership.SINGLE).build());
        nodeConfigRepository.save(NodeConfig.builder().universeId(universeId).versionId(versionId)
                .nodeType(NodeType.EXPRESSION_LINKING).contextName("expression_linking")
                .systemPromptDescription("운영자 역할").userPromptDescription(SeedOwnership.SINGLE).build());

        seedLoader.seedUniverse(universeId);

        Long main = mainVersionId();
        assertThat(promptMainRepository.findByVersionIdAndPromptNameAndDescription(
                main, "schema_linking", SeedOwnership.SINGLE).orElseThrow().isActive()).isFalse();
        assertThat(nodeConfigRepository.findByVersionIdAndNodeType(main, NodeType.SCHEMA_LINKING).orElseThrow())
                .extracting(NodeConfig::getSystemPromptDescription, NodeConfig::getUserPromptDescription)
                .containsExactly(SeedOwnership.SYSTEM, SeedOwnership.USER);
        assertThat(nodeConfigRepository.findByVersionIdAndNodeType(main, NodeType.EXPRESSION_LINKING)
                .orElseThrow())
                .extracting(NodeConfig::getSystemPromptDescription, NodeConfig::getUserPromptDescription)
                .containsExactly("운영자 역할", SeedOwnership.USER);
    }

    @Test
    @DisplayName("옛 이름의 도구 행은 지금 이름으로 바뀌고 node 배선도 따라 바뀐다 — 지금 이름 행이 따로 있으면 옛 행은 내린다")
    void formerToolNamesMoveToTheCurrentName() {
        ToolMain current = toolMainRepository.findByVersionIdAndToolName(versionId, "ListTables").orElseThrow();
        toolMainRepository.delete(current);
        toolMainRepository.save(ToolMain.builder().versionId(versionId).toolName("listModel")
                .description("옛 설명").parameters("{}").status(PromptStatus.ACTIVE).build());
        toolMainRepository.save(ToolMain.builder().versionId(versionId).toolName("SetColumnStatus")
                .description("옛 설명").parameters("{}").status(PromptStatus.ACTIVE).build());
        NodeConfig node = wireSqlAgent(SeedOwnership.SYSTEM);
        node.setToolNameList(List.of("listModel", "SetColumnStatus", "SetColumnVisibility", "remote__search"));
        nodeConfigRepository.save(node);

        seedLoader.seedUniverse(universeId);

        Long main = mainVersionId();
        assertThat(toolMainRepository.findByVersionIdAndToolName(main, "listModel")).isEmpty();
        assertThat(toolMainRepository.findByVersionIdAndToolName(main, "ListTables").orElseThrow().getDescription())
                .isEqualTo(current.getDescription());
        assertThat(toolMainRepository.findByVersionIdAndToolName(main, "SetColumnStatus").orElseThrow().isActive())
                .isFalse();
        assertThat(nodeOnMain().getToolNameList())
                .containsExactly("ListTables", "SetColumnVisibility", "remote__search");
    }

    @Test
    @DisplayName("옛 도구에서 갈라져 나온 도구는 옛 이름이 붙어 있던 node 에 함께 붙는다 — 옮긴 뒤의 배선에는 다시 붙이지 않는다")
    void toolsSplitFromAFormerNameJoinTheNodesThatCarriedIt() {
        NodeConfig node = wireSqlAgent(SeedOwnership.SYSTEM);
        node.setToolNameList(List.of("GetSettings", "EditSettings", "ListTables"));
        nodeConfigRepository.save(node);

        seedLoader.seedUniverse(universeId);

        assertThat(nodeOnMain().getToolNameList()).containsExactlyInAnyOrder("ReadResources", "ReadQuFeed",
                "ReadPipelines", "ReadProspector", "ReadStarterQuestions", "EditResources", "EditQuFeed",
                "EditPipelines", "EditProspector", "EditStarterQuestions", "ListTables");

        NodeConfig moved = nodeOnMain();
        moved.setToolNameList(List.of("ReadResources", "EditResources", "ListTables"));
        nodeConfigRepository.save(moved);

        seedLoader.seedUniverse(universeId);

        assertThat(nodeOnMain().getToolNameList()).containsExactly("ReadResources", "EditResources", "ListTables");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("toolFolds")
    @DisplayName("옛 이름 여럿이 한 도구로 접히면 행은 하나만 그 이름이 되고 나머지는 내리며, node 배선은 옛 이름이 있던 자리에 한 항목으로 합친다")
    void severalFormerToolNamesFoldIntoOne(String current, List<String> formers, String family,
                                           List<String> activeInFamily) {
        toolMainRepository.delete(toolMainRepository.findByVersionIdAndToolName(versionId, current).orElseThrow());
        for (String former : formers) {
            toolMainRepository.save(ToolMain.builder().versionId(versionId).toolName(former)
                    .description("옛 설명").parameters("{}").status(PromptStatus.ACTIVE).build());
        }
        List<String> wired = new ArrayList<>(formers);
        wired.add(1, "GetTableSchema");
        NodeConfig node = wireSqlAgent(SeedOwnership.SYSTEM);
        node.setToolNameList(wired);
        nodeConfigRepository.save(node);

        seedLoader.seedUniverse(universeId);

        Long main = mainVersionId();
        List<String> active = toolMainRepository.findByVersionId(main).stream().filter(ToolMain::isActive)
                .map(ToolMain::getToolName).toList();
        assertThat(active.stream().filter(n -> n.contains(family))).containsExactlyInAnyOrderElementsOf(activeInFamily);
        assertThat(active).doesNotContainAnyElementsOf(formers);
        assertThat(nodeOnMain().getToolNameList()).containsExactly(current, "GetTableSchema");
    }

    static Stream<Arguments> toolFolds() {
        return Stream.of(
                Arguments.of("EditCodeMappings", List.of("AddCodeMapping", "EditCodeMapping", "AddCodeValues"), "Code",
                        List.of("EditCodeMappings", "RetrieveCodeMapping", "ListCodeMappingRuns")),
                Arguments.of("EditDecodingRules", List.of("AddDecodingRule", "EditDecodingRule", "DeleteDecodingRule"),
                        "DecodingRule", List.of("EditDecodingRules", "ListDecodingRules")),
                Arguments.of("ReadTraining", List.of("ListDecisionHeads", "ListTrainingRuns", "GetTrainingRun",
                        "ListTrainingExamples"), "Training", List.of("ReadTraining", "EditTraining")),
                Arguments.of("EditTraining", List.of("ImportTrainingExamples", "SampleTrainingExamples",
                        "EditTrainingExamples", "PickTrainingExampleAnswers", "StartTrainingRun", "ApplyTrainingRun",
                        "SetDecisionMethod", "DeleteDecisionHead"), "Training", List.of("ReadTraining", "EditTraining")),
                Arguments.of("EditUniverses", List.of("AssembleUniverse", "RenameUniverse", "AssignUniverse",
                        "SaveAssignmentCondition", "DissolveUniverse"), "Universe",
                        List.of("ReadUniverses", "EditUniverses")),
                Arguments.of("EditVersions", List.of("ReviewPullRequest", "DeclinePullRequest", "MergePullRequest"),
                        "Versions", List.of("ReadVersions", "EditVersions")),
                Arguments.of("ReadEval", List.of("GetTestStatus", "ListTestRuns", "ReadAgentTest"), "Eval",
                        List.of("ReadEval", "EditEval", "SuggestAddEvalCase", "SuggestEditEvalCase",
                                "SuggestDeleteEvalCase")));
    }

    @Test
    @DisplayName("이미 선 도구로 옛 이름이 접히면 옛 행은 내리고, node 배선은 옛 이름이 있던 자리를 그 도구 하나로 합친다")
    void formerNamesFoldIntoAToolThatAlreadyStands() {
        List<String> formers = List.of("ReviewPullRequest", "DeclinePullRequest", "MergePullRequest");
        for (String former : formers) {
            toolMainRepository.save(ToolMain.builder().versionId(versionId).toolName(former)
                    .description("옛 설명").parameters("{}").status(PromptStatus.ACTIVE).build());
        }
        NodeConfig node = wireSqlAgent(SeedOwnership.SYSTEM);
        node.setToolNameList(new ArrayList<>(List.of("ReviewPullRequest", "GetTableSchema", "EditVersions",
                "MergePullRequest", "DeclinePullRequest")));
        nodeConfigRepository.save(node);

        seedLoader.seedUniverse(universeId);

        Long main = mainVersionId();
        List<String> active = toolMainRepository.findByVersionId(main).stream().filter(ToolMain::isActive)
                .map(ToolMain::getToolName).toList();
        assertThat(active).contains("EditVersions").doesNotContainAnyElementsOf(formers);
        assertThat(nodeOnMain().getToolNameList()).containsExactly("EditVersions", "GetTableSchema");
    }

    @Test
    @DisplayName("Issue 의 옛 쓰기 도구 넷으로 기동한 배포는 EditIssues 하나로 서고, node 배선도 그 자리에 EditIssues 를 둔다")
    void theFormerIssueToolsFoldIntoEditIssues() {
        toolMainRepository.delete(toolMainRepository.findByVersionIdAndToolName(versionId, "EditIssues")
                .orElseThrow());
        List<String> formers = List.of("CreateIssue", "OpenQuestion", "EditIssue", "CommentIssue");
        for (String former : formers) {
            toolMainRepository.save(ToolMain.builder().versionId(versionId).toolName(former)
                    .description("옛 설명").parameters("{}").status(PromptStatus.ACTIVE).build());
        }
        NodeConfig node = wireSqlAgent(SeedOwnership.SYSTEM);
        node.setToolNameList(List.of("CreateIssue", "ReadIssues", "OpenQuestion", "EditIssue", "CommentIssue"));
        nodeConfigRepository.save(node);

        seedLoader.seedUniverse(universeId);

        Long main = mainVersionId();
        assertThat(toolMainRepository.findByVersionId(main).stream().filter(ToolMain::isActive)
                .map(ToolMain::getToolName)
                .filter(n -> (n.contains("Issue") || n.contains("Question")) && !n.contains("StarterQuestions")))
                .containsExactlyInAnyOrder("ReadIssues", "EditIssues", "AskUserQuestion");
        assertThat(nodeOnMain().getToolNameList()).containsExactly("EditIssues", "ReadIssues");
    }

    @Test
    @DisplayName("걷힌 ReQuestion 을 쓰던 배포는 기동이 그 행을 AskUserQuestion 으로 바꾸고 node 배선을 옮긴다 — 이미 AskUserQuestion 이 있으면 하나로 합친다")
    void theRetiredReQuestionToolMovesToAskUserQuestion() {
        ToolMain current = toolMainRepository.findByVersionIdAndToolName(versionId, "AskUserQuestion").orElseThrow();
        toolMainRepository.delete(current);
        toolMainRepository.save(ToolMain.builder().versionId(versionId).toolName("ReQuestion")
                .description("사용자에게 재질의").parameters("{}").status(PromptStatus.ACTIVE).build());
        NodeConfig node = wireSqlAgent(SeedOwnership.SYSTEM);
        node.setToolNameList(List.of("ReQuestion", "GetTableSchema", "AskUserQuestion", "remote__search"));
        nodeConfigRepository.save(node);

        seedLoader.seedUniverse(universeId);

        Long main = mainVersionId();
        ToolMain moved = toolMainRepository.findByVersionIdAndToolName(main, "AskUserQuestion").orElseThrow();
        assertThat(moved.isActive()).isTrue();
        assertThat(moved.getDescription()).isEqualTo(current.getDescription());
        assertThat(toolMainRepository.findByVersionIdAndToolName(main, "ReQuestion")).isEmpty();
        assertThat(nodeOnMain().getToolNameList())
                .as("ReQuestion 은 AskUserQuestion 이 되고, 이미 있던 AskUserQuestion 과 한 항목으로 합쳐진다")
                .containsExactly("AskUserQuestion", "GetTableSchema", "remote__search");
    }

    @Test
    @DisplayName("운영자는 seed 로 시작하는 description 의 prompt 를 못 만들고 표준 도구를 못 고친다 — 같은 이름의 운영자 행은 된다")
    void operatorSurfacesRefuseProductOwnedRows() {
        Long branch = versionService.createBranchForUniverse(universeId, "owner-check", "t", "tester").getVersionId();

        for (String reserved : List.of("seed - mine", "Seed", " SEEDLING")) {
            assertThatThrownBy(() -> promptManagementService.createPrompt(promptRequest(reserved), branch))
                    .as(reserved).isInstanceOf(BusinessException.class).hasMessageContaining("제품 소유");
        }
        assertThat(promptManagementService.createPrompt(promptRequest("system"), branch).getPromptId()).isNotNull();

        ToolMain tool = toolMainRepository.findByVersionIdAndToolName(branch, "GetTableSchema").orElseThrow();
        ToolUpdateRequestDto edit = new ToolUpdateRequestDto();
        edit.setDescription("고친 설명");
        assertThatThrownBy(() -> toolManagementService.updateTool(tool.getId(), edit, branch))
                .isInstanceOf(BusinessException.class).hasMessageContaining("제품 소유");
    }

    // ===== helpers =====

    @Test
    @DisplayName("표준값·코드가 같은 재기동은 main·Branch 가 그대로인 Universe 를 건너뛰고, Branch 가 생기면 다시 맞춘다")
    void bootSkipsUniverseUnchangedSinceLastBoot() {
        seedLoader.syncAllOnBoot();
        Long main = mainVersionId();
        ToolMain row = toolMainRepository.findByVersionIdAndToolName(main, "GetTableSchema").orElseThrow();
        String stock = row.getDescription();
        // 건너뛰었는지 보는 표지 — 운영자의 편집 표면으로는 못 고치는 행이라 기동 사이에 바뀔 일이 없다.
        row.setDescription("기동 사이에 바뀐 설명");
        toolMainRepository.save(row);

        seedLoader.syncAllOnBoot();
        assertThat(mainVersionId()).as("건너뛰었으면 main 커밋이 없다").isEqualTo(main);

        versionService.createBranchForUniverse(universeId, "boot-skip", "t", "tester");
        seedLoader.syncAllOnBoot();

        Long next = mainVersionId();
        assertThat(next).isNotEqualTo(main);
        assertThat(toolMainRepository.findByVersionIdAndToolName(next, "GetTableSchema").orElseThrow()
                .getDescription()).isEqualTo(stock);
    }

    @Test
    @DisplayName("기동은 모든 Universe 의 main 을 맞춘 뒤에 Branch 를 맞춘다 — 맞추는 동안의 질의는 옛 표준값을 읽고, 질의가"
            + " 도는 것은 main 이다")
    void bootAlignsEveryMainBeforeAnyBranch() {
        Long other = universeIdFor(2);
        seedLoader.seedInto(versionService.createVersionForUniverse(other, "seed test").getVersionId());
        for (Long universe : List.of(universeId, other)) {
            Long main = versionQueryService.findMainVersion(universe).map(LayerVersion::getVersionId).orElseThrow();
            ToolMain row = toolMainRepository.findByVersionIdAndToolName(main, "ExecuteSql").orElseThrow();
            row.setDescription("옛 릴리스 표준값");
            toolMainRepository.save(row);
            versionService.createBranchForUniverse(universe, "boot-order", "t", "tester");
        }
        events.clear();

        seedLoader.syncAllOnBoot();

        List<String> order = events.stream(SemanticCacheEvents.AgentConfigChanged.class)
                .map(SemanticCacheEvents.AgentConfigChanged::reason)
                .toList();
        assertThat(order).containsExactly(
                "context seed sync main (universeId=" + universeId + ")",
                "context seed sync main (universeId=" + other + ")",
                "context seed sync (universeId=" + universeId + ")",
                "context seed sync (universeId=" + other + ")");
    }

    @Test
    @DisplayName("건너뛰는 기동도 Branch 에서 다시 켜진 실행할 코드가 없는 도구 행은 내리고 node 에서 뗀다")
    void skippedBootStillTakesDownUnhandledToolOnBranch() {
        Long branch = versionService.createBranchForUniverse(universeId, "boot-retire", "t", "tester")
                .getVersionId();
        seedLoader.syncAllOnBoot();
        Long main = mainVersionId();
        // 가져오기가 꺼져 있던 은퇴 도구를 다시 켠 Branch 를 흉내낸다.
        ToolMain ghost = toolMainRepository.save(ToolMain.builder().versionId(branch).toolName("DeleteDigest")
                .description("은퇴한 도구").parameters("{}").status(PromptStatus.ACTIVE).build());
        NodeConfig node = nodeConfigRepository.findByVersionIdAndNodeType(branch, NodeType.SQL_AGENT)
                .orElseGet(() -> NodeConfig.builder().universeId(universeId).versionId(branch)
                        .nodeType(NodeType.SQL_AGENT).build());
        node.setToolNameList(List.of("GetTableSchema", "DeleteDigest"));
        nodeConfigRepository.save(node);

        seedLoader.syncAllOnBoot();

        assertThat(mainVersionId()).as("건너뛰었다").isEqualTo(main);
        assertThat(toolMainRepository.findById(ghost.getId()).orElseThrow().isActive()).isFalse();
        assertThat(nodeConfigRepository.findByVersionIdAndNodeType(branch, NodeType.SQL_AGENT)
                .orElseThrow().getToolNameList()).containsExactly("GetTableSchema");
    }

    @Test
    @DisplayName("기동 맞추기는 해체 중인 Universe 의 main 을 옮기지 않고 Branch 도 고치지 않는다")
    void bootLeavesADissolvingUniverseAlone() {
        Long branch = versionService.createBranchForUniverse(universeId, "boot-dissolving", "t", "tester")
                .getVersionId();
        ToolMain onMain = toolMainRepository.findByVersionIdAndToolName(versionId, "GetTableSchema").orElseThrow();
        onMain.setDescription("옛 릴리스 표준값");
        toolMainRepository.save(onMain);
        ToolMain onBranch = toolMainRepository.findByVersionIdAndToolName(branch, "GetTableSchema").orElseThrow();
        onBranch.setDescription("옛 릴리스 표준값");
        toolMainRepository.save(onBranch);
        Universe universe = universeRepository.findById(universeId).orElseThrow();
        universe.markDeleting();
        universeRepository.saveAndFlush(universe);

        seedLoader.syncAllOnBoot();

        assertThat(mainVersionId()).as("해체 중인 Universe 에 main 커밋을 만들었다").isEqualTo(versionId);
        assertThat(toolMainRepository.findById(onBranch.getId()).orElseThrow().getDescription())
                .as("해체 중인 Universe 의 Branch 를 고쳤다").isEqualTo("옛 릴리스 표준값");
    }

    private static PromptCreateRequestDto promptRequest(String description) {
        PromptCreateRequestDto request = new PromptCreateRequestDto();
        request.setPromptName(SQL_AGENT);
        request.setDescription(description);
        request.setContent("이 배포만의 지시");
        return request;
    }

    private Long mainVersionId() {
        return versionQueryService.findMainVersion(universeId).map(LayerVersion::getVersionId).orElseThrow();
    }

    /** seed 이름의 sql_agent system 행을 지우고, 예약어 이전 이름으로 심겼던 배포를 흉내낸다. */
    private Long replaceSeedWithLegacy(Long version, String content) {
        PromptMain seeded = promptMainRepository
                .findByVersionIdAndPromptNameAndDescription(version, SQL_AGENT, SeedOwnership.SYSTEM).orElseThrow();
        promptContentHelper.delete(seeded.getId());
        promptMainRepository.delete(seeded);
        PromptMain legacy = promptMainRepository.save(PromptMain.builder()
                .versionId(version).promptName(SQL_AGENT).description("system")
                .status(PromptStatus.ACTIVE).build());
        promptContentHelper.write(legacy.getId(), content);
        return legacy.getId();
    }

    /** 배선은 version 의 값이다 — seed 는 main 의 새 커밋에서 그것을 옮긴다. 지금 main 의 SQL_AGENT 를 읽는다. */
    private NodeConfig nodeOnMain() {
        return nodeConfigRepository.findByVersionIdAndNodeType(mainVersionId(), NodeType.SQL_AGENT)
                .orElseThrow();
    }

    private NodeConfig wireSqlAgent(String systemDescription) {
        NodeConfig node = nodeConfigRepository.findByVersionIdAndNodeType(versionId, NodeType.SQL_AGENT)
                .orElseGet(() -> NodeConfig.builder().universeId(universeId).versionId(versionId)
                        .nodeType(NodeType.SQL_AGENT).build());
        node.setContextName(SQL_AGENT);
        node.setSystemPromptDescription(systemDescription);
        return nodeConfigRepository.save(node);
    }

    // 옛 이름으로 심긴 적 있는 본문 — prompt_history.yaml 에 지문이 있다. 지금의 seed 본문은 고칠 때마다 지문이 바뀌어
    // 옛 표준값의 표본이 되지 못한다.
    private static String legacyStock(String file) {
        try {
            return new ClassPathResource("seed-legacy/" + file).getContentAsString(StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
