package com.daquv.quvi.agent.tool;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CodeMappingCardArgs;
import com.daquv.quvi.agent.tool.dto.CardSpeech;
import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.agent.tool.dto.ListFolderButtonArgs;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.CodeMappingController;
import com.daquv.quvi.dto.codemapping.CodeMappingDto;
import com.daquv.quvi.dto.codemapping.CollectionResultDto;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.sl.codemapping.CodeMappingPortabilityService;
import com.daquv.quvi.service.workspace.SessionWorkspaceService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;

/**
 * EditCodeMappings — Code Mappings 화면의 쓰기. 정의와 직접 입력 값(addMapping·editMapping·deleteMapping·addValues·deleteValues·
 * editValue)은 {@link CodeMappingEdits} 의 길로 바로 쓰고, 지금 수집(collect)·JSON 가져오기(import)는 확인 카드다. 카드 op 의 첫
 * 호출은 화면이 거절할 것을 미리 거절하고 카드만 세우며, 카드를 누른 사람의 호출이 화면과 같은 컨트롤러로 쓴다 — 역할·범위·쓰기
 * 게이트는 그 아래가 누른 사람의 신원으로 다시 잰다. 가져오기는 이 대화의 작업 공간에 있는 파일만 읽는다 — 파일 내용은 호출 인자에
 * 실리지 않는다. 폴더 op 넷은 Code Mapping 목록의 폴더 카드다({@link ListFolderPart}).
 */
public class CodeMappingCardHandler extends AbstractToolHandler<ToolState, CodeMappingCardArgs> {

    static final List<String> OPS = List.of("addMapping", "editMapping", "deleteMapping", "addValues", "deleteValues",
            "editValue", "collect", "import", ListFolderPart.CREATE, ListFolderPart.RENAME, ListFolderPart.DELETE,
            ListFolderPart.PLACE, CodeMappingTests.OP);
    private static final Set<String> CARDS = Set.of("collect", "import");
    private static final Map<String, Set<String>> TAKES = Map.ofEntries(
            Map.entry("addMapping", Set.of("columnHint", "description", "combinedColumns", "collectionQuery",
                    "schedule")),
            Map.entry("editMapping", Set.of("columnHint", "newColumnHint", "description", "combinedColumns",
                    "collectionQuery", "schedule", "takeOperator")),
            Map.entry("deleteMapping", Set.of("columnHint")),
            Map.entry("addValues", Set.of("columnHint", "values", "allowDuplicateName")),
            Map.entry("deleteValues", Set.of("columnHint", "values")),
            Map.entry("editValue", Set.of("columnHint", "name", "codeValue", "newName", "newCodeValue",
                    "allowDuplicateName")),
            Map.entry("collect", Set.of("columnHint")),
            Map.entry("import", Set.of("file", "deleteMissing")),
            Map.entry(ListFolderPart.CREATE, Set.of("name")),
            Map.entry(ListFolderPart.RENAME, Set.of("folderId", "name")),
            Map.entry(ListFolderPart.DELETE, Set.of("folderId")),
            Map.entry(ListFolderPart.PLACE, Set.of("itemIds", "folderId")),
            Map.entry(CodeMappingTests.OP, Set.of("test", "schedule", "collectionQuery")));

    private static final String SCREEN = "Code Mappings screen";
    // 카드에 한 줄씩 보이는 mapping 의 수 — 나머지는 effect 의 수로만 선다.
    private static final int CARD_ROWS = 50;

    private final CodeMappingController controller;
    private final VersionWriteGuard writeGuard;
    private final SessionWorkspaceService workspace;
    private final CodeMappingEdits edits;
    private final ListFolderPart folders;
    private final CodeMappingTests tests;

    /**
     * @param edits   null 이면 정의·직접 입력 값의 op 가 이 자리에서 돌지 않는다고 답한다
     * @param folders Code Mapping 목록의 폴더 — null 이면 폴더 op 가 거절된다
     */
    public CodeMappingCardHandler(CodeMappingController controller, VersionWriteGuard writeGuard,
                                  SessionWorkspaceService workspace, CodeMappingEdits edits,
                                  ListFolderPart folders) {
        super(CodeMappingCardArgs.class);
        this.controller = controller;
        this.writeGuard = writeGuard;
        this.workspace = workspace;
        this.edits = edits;
        this.folders = folders;
        this.tests = new CodeMappingTests(controller);
    }

    /** 폴더 카드가 실을 인자 — 누르면 같은 폴더 op 로 이 도구가 다시 불린다. */
    public static CodeMappingCardArgs folderCard(String op, String folderId, Map<String, Object> values) {
        ListFolderButtonArgs a = ListFolderPart.toolArgs(folderId, values);
        return CodeMappingCardArgs.folder(op, a.name(), a.folderId(), a.itemIds());
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.EDIT_CODE_MAPPINGS.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, CodeMappingCardArgs args) {
        if (args.op() == null || args.op().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "op is required: one of " + OPS);
        }
        String op = OPS.stream().filter(o -> o.equalsIgnoreCase(args.op().strip())).findFirst().orElse(null);
        if (op == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "op `" + args.op() + "` is not one of " + OPS);
        }
        String untaken = untaken(op, args);
        if (untaken != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, untaken);
        }
        // 미리보기는 아무것도 쓰지 않아 Branch 도 카드도 없다 — main 위에서도 곧바로 돈다.
        if (CodeMappingTests.OP.equals(op)) {
            return tests.run(state, args);
        }
        // 폴더는 Version 밖이라 Branch 를 열지 않는다 — main 위에서도 카드가 선다.
        if (ListFolderPart.OPS.contains(op)) {
            if (folders == null) {
                return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "Code Mapping folders cannot be changed "
                        + "here; a person changes them on the " + SCREEN + ".");
            }
            return folders.press(state, toolName, op, args.folderId(),
                    new ListFolderButtonArgs(args.name(), args.itemIds(), args.folderId()), args.confirm());
        }
        boolean card = CARDS.contains(op);
        if (card && !state.hasScreenForCards()) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "A collection or a JSON import is applied by a"
                    + " person pressing a card in the console conversation screen, so it cannot be done here. A person"
                    + " does it on the " + SCREEN + ".");
        }
        // 지금 수집 말고는 Branch 에 쓴다 — 지금 수집은 함께 쓰는 수집 값이라 main 위에서도 카드가 선다. 이름으로는 갈리지 않아
        // dispatcher 대신 여기서 Branch 를 요구하고 연다(BranchWriteTools.HANDLER_GATED). 카드가 싣는 versionId 가 그 Branch 이도록
        // versionId 를 읽기 전에 연다.
        if (!"collect".equals(op)) {
            String required = state.branchRequired();
            if (required != null) {
                return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, required);
            }
            state.beforeBranchWrite();
        }
        if (!card) {
            if (edits == null) {
                return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE,
                        "Code Mappings cannot be changed here; a person changes them on the " + SCREEN + ".");
            }
            return edits.apply(state, op, args);
        }
        Long versionId = state.getVersionId();
        if (versionId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        }
        boolean apply = state.confirms(args.confirm());
        return "collect".equals(op) ? collect(state, toolName, versionId, args, apply)
                : importFile(state, toolName, versionId, args, apply);
    }

    /** @return op 가 받지 않는 인자를 준 호출의 거절 사유, 없으면 null. 카드만 싣는 인자(sessionId·sha256·confirm)는 대조하지 않는다 */
    private static String untaken(String op, CodeMappingCardArgs args) {
        Map<String, Object> given = new LinkedHashMap<>();
        given.put("columnHint", args.columnHint());
        given.put("newColumnHint", args.newColumnHint());
        given.put("description", args.description());
        given.put("combinedColumns", args.combinedColumns());
        given.put("collectionQuery", args.collectionQuery());
        given.put("schedule", args.schedule());
        given.put("values", args.values());
        given.put("file", args.file());
        given.put("deleteMissing", args.deleteMissing());
        given.put("name", args.name());
        given.put("codeValue", args.codeValue());
        given.put("newName", args.newName());
        given.put("newCodeValue", args.newCodeValue());
        given.put("allowDuplicateName", args.allowDuplicateName());
        given.put("folderId", args.folderId());
        given.put("itemIds", args.itemIds());
        given.put("test", args.test());
        given.put("takeOperator", args.takeOperator());
        Set<String> taken = TAKES.get(op);
        Set<String> extra = new TreeSet<>();
        given.forEach((field, value) -> {
            if (value != null && !taken.contains(field)) {
                extra.add(field);
            }
        });
        return extra.isEmpty() ? null : "op " + op + " does not take " + extra + "; it takes " + new TreeSet<>(taken);
    }

    private String collect(ToolState state, String toolName, Long versionId, CodeMappingCardArgs args,
                           boolean apply) {
        String hint = CodeMappingReadHandler.strip(args.columnHint());
        if (hint == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "columnHint is required — a `mappings[].columnHint` from RetrieveCodeMapping");
        }
        List<CodeMappingDto> all = CodeMappingReadHandler.mappings(controller, versionId);
        CodeMappingDto m = CodeMappingReadHandler.find(all, hint);
        if (m == null) {
            return CodeMappingReadHandler.notFound(all, hint);
        }
        if (apply) {
            CollectionResultDto result = CodeMappingReadHandler.dataOf(controller.collect(m.getId()));
            if (result == null || !result.isSuccess()) {
                return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "Collection of " + m.getColumnHint()
                        + " failed: " + (result == null ? "no result" : result.getMessage())
                        + " — its collected values stay as they were.");
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("message", "Collected " + result.getCollectedCount() + " values for " + m.getColumnHint() + ".");
            data.put("columnHint", m.getColumnHint());
            data.put("collectedCount", result.getCollectedCount());
            return ToolResponse.success(data);
        }
        // CodeMappingController#collect 와 같은 줄 — 사람이 누르는 수집은 PR 없이 active main 이 읽는 값을 바꾸어 Maintainer 만 한다.
        if (!AuthContext.hasRole(QuviRole.SL_MAINTAINER)) {
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, "A collection is run by a Semantic Layer Maintainer:"
                    + " it changes the collected values active main reads at once, without a Pull Request.");
        }
        String query = CodeMappingReadHandler.strip(m.getCollectionQuery());
        if (query == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, m.getColumnHint() + " has no collection query"
                    + " — its names are entered by hand only. Give it one with op editMapping first.");
        }
        int count = m.getAutoValueCount() == null ? 0 : m.getAutoValueCount();
        CardValue from = m.getLastCollectedAt() == null ? CardValue.word("value.neverCollected", "n", count)
                : CardValue.word("value.collectedAt", "n", count, "at",
                        DocumentQueryCardHandler.minute(m.getLastCollectedAt()));
        List<ConfirmRequiredData.Change> changes = List.of(ConfirmRequiredData.Change.named(
                Said.of("item.collectedValuesOf", "target", m.getColumnHint()), from,
                CardValue.word("value.collectionQueryRows")));
        CodeMappingCardArgs card = CodeMappingCardArgs.collect(m.getColumnHint());
        CardSpeech speech = CardSpeech.of(Said.of("lead.codeMapping.collect", "target", m.getColumnHint()),
                        Said.of("effect.codeMapping.collect", "operator", m.getCollectionOperatorUserId()))
                .forAgent("ListCodeMappingRuns reads the collection log.");
        return ToolResponse.success(ConfirmRequiredData.forSettingArea(m.getColumnHint(), changes, List.of(),
                List.of(), speech, SCREEN, false, state, toolName, card));
    }

    private String importFile(ToolState state, String toolName, Long versionId, CodeMappingCardArgs args,
                              boolean apply) {
        // [적용] 은 대화 밖에서 돈다 — 카드를 세울 때의 작업 공간을 카드가 들고 간다. 첫 호출은 agent 가 준 값을 읽지 않는다.
        WorkspaceFiles.CardFile read = WorkspaceFiles.readForCard(workspace, state, args.file(), apply,
                args.sessionId());
        if (read.error() != null) {
            return read.error();
        }
        String file = read.name();
        byte[] bytes = read.bytes();
        String digest = read.sha256();
        String sessionId = apply ? args.sessionId() : state.getSessionId();
        Map<String, Object> payload;
        try {
            payload = JsonMappers.DEFAULT.readValue(bytes, new TypeReference<Map<String, Object>>() {});
        } catch (IOException e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "'" + file + "' is not a JSON object — a file"
                    + " the Semantic Layer screen's or the " + SCREEN + "'s export wrote, with a codeMappings array.");
        }
        Object raw = payload == null ? null : payload.get(CodeMappingPortabilityService.PAYLOAD_KEY);
        if (!(raw instanceof List<?> rows)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "'" + file + "' has no codeMappings array — a"
                    + " file the Semantic Layer screen's or the " + SCREEN + "'s export wrote. Its keys are "
                    + (payload == null ? "none" : payload.keySet()));
        }
        boolean deleteMissing = Boolean.TRUE.equals(args.deleteMissing());
        if (apply) {
            String changed = WorkspaceFiles.changedSinceCard(read, args.sha256());
            if (changed != null) {
                return changed;
            }
            Map<String, Object> summary = CodeMappingReadHandler.dataOf(
                    controller.importJson(null, versionId, deleteMissing, payload));
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("message", "Imported '" + file + "' into this Branch.");
            if (summary != null) {
                data.putAll(summary);
            }
            return ToolResponse.success(data);
        }
        // 화면의 가져오기가 거절할 것 — 쓰기 역할과 쓸 수 있는 Branch(main·PR 이 열린 Branch 는 아니다).
        if (!AuthContext.hasRole(QuviRole.SL_EDITOR)) {
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED,
                    "A Code Mapping import is applied by a Semantic Layer Editor.");
        }
        writeGuard.checkWritable(versionId);
        return ToolResponse.success(importCard(state, toolName, versionId, file, rows, deleteMissing,
                CodeMappingCardArgs.importFile(file, deleteMissing, sessionId, digest)));
    }

    // 가져오기를 미리 돌리지 않고 Column Hint 만 견준다 — 무엇이 더해지고 갈리고 지워지는지는 그것으로 정해진다.
    private ConfirmRequiredData importCard(ToolState state, String toolName, Long versionId, String file,
                                           List<?> rows, boolean deleteMissing, CodeMappingCardArgs card) {
        List<CodeMappingDto> current = CodeMappingReadHandler.mappings(controller, versionId);
        Set<String> inFile = new LinkedHashSet<>();
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        int added = 0;
        int replaced = 0;
        int skipped = 0;
        for (Object row : rows) {
            Object hintValue = row instanceof Map<?, ?> map ? map.get("columnHint") : null;
            String hint = hintValue == null ? null : CodeMappingReadHandler.strip(String.valueOf(hintValue));
            if (hint == null || !inFile.add(hint)) {
                skipped++;
                continue;
            }
            Object manual = ((Map<?, ?>) row).get("manualValues");
            Integer values = manual instanceof List<?> list ? list.size() : null;
            CodeMappingDto existing = CodeMappingReadHandler.find(current, hint);
            if (existing == null) {
                added++;
                addRow(changes, ConfirmRequiredData.Change.named(Said.data(hint), null, values == null
                        ? CardValue.word("value.added") : CardValue.word("value.codeMapping.addedWith", "n", values)));
            } else {
                replaced++;
                addRow(changes, ConfirmRequiredData.Change.named(Said.data(hint), CardValue.word("value.onThisBranch"),
                        values == null ? CardValue.word("value.codeMapping.replaced")
                                : CardValue.word("value.codeMapping.replacedWith", "n", values)));
            }
        }
        List<String> absent = current.stream().map(CodeMappingDto::getColumnHint)
                .filter(h -> inFile.stream().noneMatch(h::equalsIgnoreCase)).toList();
        if (deleteMissing) {
            absent.forEach(h -> addRow(changes, ConfirmRequiredData.Change.named(Said.data(h),
                    CardValue.word("value.onThisBranch"), CardValue.word("value.deleted"))));
        }
        CardSpeech speech = CardSpeech.of(Said.of("lead.codeMapping.import", "file", file), Said.all(
                Said.of("effect.codeMapping.import", "added", added, "replaced", replaced),
                absent.isEmpty() ? null : Said.of(deleteMissing ? "effect.codeMapping.import.removes"
                        : "effect.codeMapping.import.keeps", "n", absent.size()),
                skipped == 0 ? null : Said.of("effect.codeMapping.import.skips", "n", skipped),
                Said.of("effect.codeMapping.import.operator"),
                changes.size() < CARD_ROWS ? null : Said.of("effect.firstRowsOnly", "n", CARD_ROWS)));
        return ConfirmRequiredData.forSettingArea(file, changes, List.of(), List.of(), speech, SCREEN, false, state,
                toolName, card);
    }

    private static void addRow(List<ConfirmRequiredData.Change> changes, ConfirmRequiredData.Change change) {
        if (changes.size() < CARD_ROWS) {
            changes.add(change);
        }
    }

}
