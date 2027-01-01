package com.daquv.quvi.service.tooltuning;

import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.dto.tool.ToolDefinition;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.mcp.McpToolEntry;
import com.daquv.quvi.service.mcp.McpToolService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.tooltuning.ResponseRule.Mode;
import com.daquv.quvi.util.JsonMappers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Tool Tuning 은 main 에 닿지 않는다. main 커밋은 칸이 있어도 읽히지 않고, diff 적용은 main 대상이면
 * 쓰지 않으며, 쓰기는 version 쓰기 게이트를 지난 Branch 만 받는다. 모양이 틀린 규칙과 agent 에 닿지 않을 tool 이름은 저장되지
 * 않는다.
 *
 * Rule: CTX-I10, CTX-I11
 */
class ToolTuningServiceTest {

    private static final long BRANCH = 11L;
    private static final long MAIN = 10L;

    private final TextStoreService textStore = mock(TextStoreService.class);
    private final LayerVersionRepository versions = mock(LayerVersionRepository.class);
    private final VersionWriteGuard guard = mock(VersionWriteGuard.class);
    private final ToolMainRepository tools = mock(ToolMainRepository.class);
    private final McpToolService mcp = mock(McpToolService.class);
    private ToolTuningService service;

    @BeforeEach
    void setUp() {
        service = new ToolTuningService(textStore, versions, guard, tools, mcp);
        when(tools.findByVersionIdAndStatus(BRANCH, PromptStatus.ACTIVE))
                .thenReturn(List.of(ToolMain.builder().versionId(BRANCH).toolName("ExecuteSql").build()));
        when(mcp.listAvailable()).thenReturn(List.of(new McpToolEntry(null, "search",
                ToolDefinition.builder().name("docs__search").build())));
        when(versions.findById(MAIN)).thenReturn(Optional.of(version("main")));
        when(versions.findById(BRANCH)).thenReturn(Optional.of(version("tune-1")));
    }

    private static LayerVersion version(String branchName) {
        return LayerVersion.builder().branchName(branchName).build();
    }

    private void stored(long versionId, String json) {
        when(textStore.read(TextStoreEntityType.VERSION_TOOL_TUNING, String.valueOf(versionId), "body")).thenReturn(json);
    }

    private static final String BODY = "{\"descriptions\":{\"ExecuteSql\":\"tuned\"},\"responses\":[]}";

    @Test
    void branchReadsItsTuningButMainCommitNeverDoes() {
        stored(BRANCH, BODY);
        stored(MAIN, BODY);

        assertThat(service.descriptionOf(BRANCH, "ExecuteSql")).contains("tuned");
        assertThat(service.descriptionOf(MAIN, "ExecuteSql")).isEmpty();
        assertThat(service.tune(MAIN, "ExecuteSql", "{\"success\":true}")).isEqualTo("{\"success\":true}");
    }

    // 응답 규칙이 tool 을 대소문자 없이 고르듯 설명도 그렇다 — 정확히 찾으면 저장되고 diff 에 보이는 설명이 agent 에 닿지 않는다.
    @Test
    void aDescriptionReachesItsToolWhateverTheCase() {
        stored(BRANCH, "{\"descriptions\":{\"executeSql\":\"tuned\"},\"responses\":[]}");

        assertThat(service.descriptionOf(BRANCH, "ExecuteSql")).contains("tuned");
        assertThat(service.descriptionsOf(BRANCH).getOrDefault("EXECUTESQL", "product")).isEqualTo("tuned");
    }

    @Test
    void twoDescriptionsForTheSameToolInAnotherCaseAreRejected() {
        assertThatThrownBy(() -> ToolTuningService.validated(new ToolTuning(
                Map.of("ExecuteSql", "a", "executeSql ", "b"), List.of())))
                .hasMessageContaining("두 번");
    }

    @Test
    void noCellMeansProductValuesAndNoVersionMeansNothing() {
        assertThat(service.descriptionOf(BRANCH, "ExecuteSql")).isEmpty();
        assertThat(service.descriptionOf(null, "ExecuteSql")).isEmpty();
    }

    @Test
    void brokenCellFallsBackToProductValuesInsteadOfFailingTheQuery() {
        stored(BRANCH, "{not json");

        assertThat(service.descriptionOf(BRANCH, "ExecuteSql")).isEmpty();
    }

    @Test
    void storedNullEntriesFallBackToProductValuesInsteadOfFailingTheQuery() {
        stored(BRANCH, "{\"descriptions\":{\"ExecuteSql\":null},\"responses\":[]}");
        assertThat(service.read(BRANCH)).isEqualTo(ToolTuning.EMPTY);

        stored(BRANCH, "{\"descriptions\":{},\"responses\":[null]}");
        String error = "{\"success\":false,\"error\":{\"code\":\"X\",\"message\":\"m\"}}";
        assertThat(service.tune(BRANCH, "ExecuteSql", error)).isEqualTo(error);
        assertThat(service.snapshot(BRANCH)).isEmpty();
    }

    @Test
    void writeGoesThroughTheVersionWriteGate() {
        ToolTuning next = new ToolTuning(Map.of("ExecuteSql", "tuned"), List.of());

        assertThat(service.replace(BRANCH, next)).isTrue();

        verify(guard).rejectIfNotWritable(BRANCH);
        verify(textStore).write(eq(TextStoreEntityType.VERSION_TOOL_TUNING), eq("11"), eq("body"), anyString());
    }

    @Test
    void gateRefusalMeansNothingIsWritten() {
        org.mockito.Mockito.doThrow(new BusinessException(com.daquv.quvi.exception.ExceptionMessage.MAIN_VERSION_NOT_WRITABLE))
                .when(guard).rejectIfNotWritable(MAIN);

        assertThatThrownBy(() -> service.replace(MAIN, new ToolTuning(Map.of("ExecuteSql", "x"), List.of())))
                .isInstanceOf(BusinessException.class);
        verify(textStore, never()).write(any(), anyString(), anyString(), anyString());
    }

    @Test
    void unchangedValueDoesNotTouchTheGate() {
        stored(BRANCH, BODY);

        assertThat(service.replace(BRANCH, new ToolTuning(Map.of("ExecuteSql", "tuned"), List.of()))).isFalse();
        verify(guard, never()).rejectIfNotWritable(any());
    }

    @Test
    void malformedRulesAreRejected() {
        ResponseRule ok = new ResponseRule("r1", "ExecuteSql", "SQL_EXECUTION_ERROR", null, Mode.REPLACE, "x");
        assertThatThrownBy(() -> ToolTuningService.validated(new ToolTuning(Map.of(), List.of(ok, ok))))
                .hasMessageContaining("겹칩니다");
        assertThatThrownBy(() -> ToolTuningService.validated(new ToolTuning(Map.of(), List.of(
                new ResponseRule("bad id", "ExecuteSql", "X", null, Mode.REPLACE, "x")))))
                .hasMessageContaining("규칙 id");
        assertThatThrownBy(() -> ToolTuningService.validated(new ToolTuning(Map.of(), List.of(
                new ResponseRule("s1", "ExecuteSql", ResponseRule.SUCCESS, null, Mode.REPLACE, "x")))))
                .hasMessageContaining("APPEND");
        assertThatThrownBy(() -> ToolTuningService.validated(new ToolTuning(Map.of("ExecuteSql", " "), List.of())))
                .hasMessageContaining("비어");
    }

    // 설명은 그 version 의 native tool 정의에만 덮인다 — MCP tool 이나 없는 이름의 설명은 저장되면 diff 와 Agent 화면에 tuned 로
    // 서지만 agent 는 읽지 않는다.
    @Test
    void aDescriptionForAToolTheAgentDoesNotReadFromThisBranchIsRefused() {
        assertThatThrownBy(() -> service.replace(BRANCH, new ToolTuning(Map.of("docs__search", "x"), List.of())))
                .isInstanceOf(BusinessException.class).hasMessageContaining("docs__search");
        assertThatThrownBy(() -> service.replace(BRANCH, new ToolTuning(Map.of("ExecuteSqll", "x"), List.of())))
                .isInstanceOf(BusinessException.class).hasMessageContaining("ExecuteSqll");
        verify(textStore, never()).write(any(), anyString(), anyString(), anyString());

        assertThat(service.replace(BRANCH, new ToolTuning(Map.of("executeSql", "x"), List.of()))).isTrue();
    }

    // MCP tool 의 응답도 quvi-data 가 봉투에 싸서 돌려주므로 규칙이 닿는다 — 닿지 않는 것은 어느 tool 도 아닌 이름뿐이다.
    @Test
    void aRuleIsKeptForAnMcpToolButRefusedForANameNoToolAnswersTo() {
        ResponseRule onMcp = new ResponseRule("m1", "docs__search", ResponseRule.SUCCESS, null, Mode.APPEND, "x");
        ResponseRule onNothing = new ResponseRule("n1", "ExecuteSqll", "E", null, Mode.REPLACE, "x");

        assertThatThrownBy(() -> service.replace(BRANCH, new ToolTuning(Map.of(), List.of(onMcp, onNothing))))
                .isInstanceOf(BusinessException.class).hasMessageContaining("n1");
        verify(textStore, never()).write(any(), anyString(), anyString(), anyString());

        assertThat(service.replace(BRANCH, new ToolTuning(Map.of(), List.of(onMcp)))).isTrue();
    }

    // 검사는 이번 저장이 넣거나 바꾼 항목에만 걸린다 — 저장 뒤 꺼진 tool 의 설명이나 서버가 잠깐 끊긴 MCP tool 의 규칙이 남아
    // 있어도, 그것을 건드리지 않는 저장은 받는다. 그 항목을 고치는 저장은 거절된다.
    @Test
    void entriesTheSaveLeavesAloneDoNotBlockIt() {
        stored(BRANCH, "{\"descriptions\":{\"RetiredTool\":\"old\"},\"responses\":[{\"id\":\"m1\",\"tool\":"
                + "\"docs__search\",\"code\":\"SUCCESS\",\"mode\":\"APPEND\",\"text\":\"x\"}]}");
        when(mcp.listAvailable()).thenReturn(List.of());
        ResponseRule onMcp = new ResponseRule("m1", "docs__search", ResponseRule.SUCCESS, null, Mode.APPEND, "x");

        assertThat(service.replace(BRANCH, new ToolTuning(Map.of("RetiredTool", "old", "ExecuteSql", "new"),
                List.of(onMcp)))).isTrue();

        assertThatThrownBy(() -> service.replace(BRANCH, new ToolTuning(Map.of("RetiredTool", "changed"),
                List.of(onMcp)))).isInstanceOf(BusinessException.class).hasMessageContaining("RetiredTool");
        ResponseRule changed = new ResponseRule("m1", "docs__search", ResponseRule.SUCCESS, null, Mode.APPEND, "y");
        assertThatThrownBy(() -> service.replace(BRANCH, new ToolTuning(Map.of("RetiredTool", "old"),
                List.of(changed)))).isInstanceOf(BusinessException.class).hasMessageContaining("m1");
    }

    // 요청 본문의 null 칸·null 규칙이 본문을 읽는 단계에서 일반 오류로 끝나지 않고, 어느 칸이 틀렸는지 말하는 거절에 닿는다.
    @Test
    void nullEntriesInTheRequestBodyReachTheFieldMessage() throws Exception {
        ToolTuning nullDescription = JsonMappers.DEFAULT.readValue(
                "{\"descriptions\":{\"ExecuteSql\":null}}", ToolTuning.class);
        ToolTuning nullRule = JsonMappers.DEFAULT.readValue("{\"responses\":[null]}", ToolTuning.class);

        assertThatThrownBy(() -> ToolTuningService.validated(nullDescription))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("tool 'ExecuteSql' 의 설명이 비어");
        assertThatThrownBy(() -> ToolTuningService.validated(nullRule))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("규칙 id");
    }

    @Test
    void applyDiffNeverWritesToMain() {
        stored(BRANCH, BODY);
        DiffEntry entry = DiffEntry.builder().category(DiffCategory.TOOL_TUNING)
                .name("description:ExecuteSql").status(DiffStatus.MODIFIED).build();

        service.applyDiff(entry, MAIN, BRANCH);

        verify(textStore, never()).write(any(), anyString(), anyString(), anyString());
        verify(textStore, never()).deleteByEntity(any(), anyString());
    }

    @Test
    void applyDiffOnABranchCopiesTheItemFromTheSource() {
        stored(BRANCH, "{\"descriptions\":{},\"responses\":[]}");
        stored(12L, BODY);
        when(versions.findById(12L)).thenReturn(Optional.of(version("run-snapshot")));
        DiffEntry entry = DiffEntry.builder().category(DiffCategory.TOOL_TUNING)
                .name("description:ExecuteSql").status(DiffStatus.ADDED).build();

        service.applyDiff(entry, BRANCH, 12L);

        verify(textStore).write(eq(TextStoreEntityType.VERSION_TOOL_TUNING), eq("11"), eq("body"),
                org.mockito.ArgumentMatchers.contains("tuned"));
    }

    private static String rule(String id, String text) {
        return "{\"id\":\"" + id + "\",\"tool\":\"ExecuteSql\",\"code\":\"E\",\"mode\":\"REPLACE\",\"text\":\"" + text + "\"}";
    }

    private static String rules(String... rules) {
        return "{\"descriptions\":{},\"responses\":[" + String.join(",", rules) + "]}";
    }

    private List<String> ruleOrderWrittenAfter(String name, DiffStatus status) throws Exception {
        when(versions.findById(12L)).thenReturn(Optional.of(version("main-head")));
        service.applyDiff(DiffEntry.builder().category(DiffCategory.TOOL_TUNING).name(name).status(status).build(),
                BRANCH, 12L);
        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(textStore).write(eq(TextStoreEntityType.VERSION_TOOL_TUNING), eq("11"), eq("body"), json.capture());
        return JsonMappers.DEFAULT.readValue(json.getValue(), ToolTuning.class).responses().stream()
                .map(r -> r.id() + "=" + r.text()).toList();
    }

    // 규칙 순서는 같은 code 에서 어느 REPLACE 가 이기는지를 정하는데 diff 에는 보이지 않는다 — 한 규칙을 적용해도 나머지와의 앞뒤는 그대로다.
    @Test
    void applyingOneRuleKeepsItsPlaceAmongTheOthers() throws Exception {
        stored(BRANCH, rules(rule("a", "old"), rule("b", "b")));
        stored(12L, rules(rule("a", "new"), rule("b", "b")));

        assertThat(ruleOrderWrittenAfter("response:a", DiffStatus.MODIFIED)).containsExactly("a=new", "b=b");
    }

    @Test
    void anAddedRuleLandsBesideItsNeighbourInTheSource() throws Exception {
        stored(BRANCH, rules(rule("b", "b"), rule("c", "c")));
        stored(12L, rules(rule("a", "a"), rule("b", "b"), rule("c", "c")));

        assertThat(ruleOrderWrittenAfter("response:a", DiffStatus.ADDED)).containsExactly("a=a", "b=b", "c=c");
    }

    // 읽지 못하는 저장값(다른 release 가 쓴 모르는 mode 등)을 비운 값으로 읽어 되쓰면 Branch 의 나머지 Tool Tuning 이 말 없이 사라진다.
    private static final String UNREADABLE = "{not json";

    @Test
    void applyDiffStopsInsteadOfOverwritingAnUnreadableTarget() {
        stored(BRANCH, UNREADABLE);
        stored(12L, BODY);
        when(versions.findById(12L)).thenReturn(Optional.of(version("run-snapshot")));
        DiffEntry entry = DiffEntry.builder().category(DiffCategory.TOOL_TUNING)
                .name("description:ExecuteSql").status(DiffStatus.ADDED).build();

        assertThatThrownBy(() -> service.applyDiff(entry, BRANCH, 12L)).isInstanceOf(BusinessException.class);
        verify(textStore, never()).write(any(), anyString(), anyString(), anyString());
    }

    @Test
    void forkStopsInsteadOfStartingTheNewBranchEmptyFromAnUnreadableSource() {
        stored(BRANCH, UNREADABLE);

        assertThatThrownBy(() -> service.forkToScope(BRANCH, 12L)).isInstanceOf(BusinessException.class);
        verify(textStore, never()).write(any(), anyString(), anyString(), anyString());
        verify(textStore, never()).deleteByEntity(any(), anyString());
    }

    @Test
    void savingOverAnUnreadableValueIsAChangeSoItCanBeCleared() {
        stored(BRANCH, UNREADABLE);

        assertThat(service.replace(BRANCH, ToolTuning.EMPTY)).isTrue();
        verify(textStore).deleteByEntity(TextStoreEntityType.VERSION_TOOL_TUNING, "11");
    }

    @Test
    void snapshotNamesOneItemPerToolDescriptionAndPerRule() {
        stored(BRANCH, "{\"descriptions\":{\"ExecuteSql\":\"tuned\"},\"responses\":["
                + "{\"id\":\"r1\",\"tool\":\"ExecuteSql\",\"code\":\"SUCCESS\",\"mode\":\"APPEND\",\"text\":\"t\"}]}");

        assertThat(service.snapshot(BRANCH)).containsOnlyKeys("description:ExecuteSql", "response:r1");
    }
}
