package com.daquv.quvi.agent.tool;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.EditDocumentArgs;
import com.daquv.quvi.agent.tool.dto.ListFolderButtonArgs;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.document.DocumentEntryService;

/**
 * Semantic Layer 화면의 Document 탭에 쓴다. op 가 없으면 이 대화의 Branch 에서 Document 하나의 name·description 을 쓰거나 Document
 * Indexer 의 항목으로 되돌리고, op 가 있으면 Document Query 의 카드({@link DocumentQueryCardHandler})나 Document Query 목록의
 * 폴더 카드({@link ListFolderPart})를 세운다.
 *
 * <p>Branch 는 dispatcher 가 아니라 여기서 마련한다(BranchWriteTools 의 HANDLER_GATED) — 지금 Index 는 active main 의 문장으로 돌아
 * Branch 를 열지 않는다.
 */
public class EditDocumentHandler extends AbstractToolHandler<ToolState, EditDocumentArgs> {

    private static final List<String> OPS = Stream.concat(DocumentQueryCardHandler.OPS.stream(),
            ListFolderPart.OPS.stream()).toList();

    private final DocumentEntryService entryService;
    private final SettingService settingService;
    private final DocumentQueryCardHandler queries;
    private final ListFolderPart folders;

    /**
     * @param queries Document Query 의 카드를 세우는 것 — 그 bean 이 없는 자리(시험 context)에서는 null 이고, 그 op 는 거절된다
     * @param folders Document Query 목록의 폴더 — null 이면 폴더 op 가 거절된다
     */
    public EditDocumentHandler(DocumentEntryService entryService, SettingService settingService,
                               DocumentQueryCardHandler queries, ListFolderPart folders) {
        super(EditDocumentArgs.class);
        this.entryService = entryService;
        this.settingService = settingService;
        this.queries = queries;
        this.folders = folders;
    }

    /** 폴더 카드가 실을 인자 — 누르면 같은 폴더 op 로 이 도구가 다시 불린다. */
    public static EditDocumentArgs folderCard(String op, String folderId, Map<String, Object> values) {
        ListFolderButtonArgs a = ListFolderPart.toolArgs(folderId, values);
        return new EditDocumentArgs(op, a.name(), null, null, null, null, null, null, null, a.folderId(), a.itemIds());
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.EDIT_DOCUMENT.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, EditDocumentArgs args) {
        if (args.op() != null && !args.op().isBlank()) {
            return queryOp(state, toolName, args);
        }
        // 카드는 Document Query 의 op 만 세운다 — 항목 쓰기를 카드의 [적용] 으로 부르면 카드 없는 쓰기가 카드 길로 돈다.
        if (state.isConfirmCardApply()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "A confirmation card applies only a Document "
                    + "Query op; a Document's entry is written by EditDocument without a card.");
        }
        String branch = EditContextHandler.branchForWrite(state);
        if (branch != null) {
            return branch;
        }
        return writeEntry(state, args);
    }

    private String queryOp(ToolState state, String toolName, EditDocumentArgs args) {
        String op;
        try {
            op = ReadToolResponse.oneOf("op", args.op(), OPS);
        } catch (ReadToolResponse.Rejected e) {
            return e.response;
        }
        // 폴더는 Version 밖이라 Branch 를 열지 않는다 — main 위에서도 카드가 선다.
        if (ListFolderPart.OPS.contains(op)) {
            if (folders == null) {
                return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "Document Query folders cannot be changed "
                        + "here.");
            }
            return folders.press(state, toolName, op, args.folderId(),
                    new ListFolderButtonArgs(args.name(), args.itemIds(), args.folderId()), args.confirm());
        }
        if (queries == null) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "Document Queries cannot be changed here.");
        }
        String noScreen = DocumentQueryCardHandler.noScreen(state);
        if (noScreen != null) {
            return noScreen;
        }
        // 등록·수정·거두기는 Branch 의 행이다. 지금 Index 는 active main 의 관측이라 Branch 를 열지 않는다.
        if (!DocumentQueryCardHandler.INDEX.equals(op)) {
            String branch = EditContextHandler.branchForWrite(state);
            if (branch != null) {
                return branch;
            }
        }
        return queries.handle(state, toolName, op, args);
    }

    private String writeEntry(ToolState state, EditDocumentArgs args) {
        if (args.name() == null || args.name().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "name is required — the name ListDocuments returned");
        }
        boolean revert = Boolean.TRUE.equals(args.revert());
        if (revert && (args.newName() != null || args.description() != null)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "revert=true takes no newName or description — it removes this Branch's written entry");
        }
        if (!revert && args.newName() == null && args.description() == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "Give newName, description, or revert=true");
        }
        Long versionId = state.getVersionId();
        if (versionId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        }
        try {
            Long universeId = UniverseScope.universeIdOf(state, settingService);
            if (universeId == null) {
                return UniverseScope.notConfigured(state);
            }
            Map<String, Object> data = new LinkedHashMap<>();
            if (revert) {
                data.put("document", entryService.revert(universeId, versionId, null, args.name().trim()));
                data.put("message", "Reverted to the Document Indexer's entry on branch " + versionId);
            } else {
                DocumentEntryService.Written written = entryService.write(universeId, versionId, null,
                        args.name().trim(), args.newName(), args.description(), state.getUserId());
                data.put("document", written.document());
                data.put("citationWarnings", written.warnings());
                data.put("message", "Written on branch " + versionId);
            }
            return ToolResponse.success(data);
        } catch (DocumentEntryService.NoChange e) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT, buildNoOpMessage(e.getCurrentName(),
                    e.getCurrentDescription()));
        }
    }

    private static String buildNoOpMessage(String currentName, String currentDescription) {
        return "No change applied — the submitted values already match the saved Document entry on this branch "
                + "(nothing was written). If the text you intend to add/remove is not present below, you are likely "
                + "editing a different Document. If it is already correct, do NOT re-submit the same edit.\n"
                + "--- current name ---\n" + currentName + "\n"
                + "--- current description ---\n" + (currentDescription == null ? "" : currentDescription);
    }
}
