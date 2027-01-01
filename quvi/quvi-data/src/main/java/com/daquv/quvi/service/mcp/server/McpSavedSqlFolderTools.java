package com.daquv.quvi.service.mcp.server;

import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.daquv.quvi.dto.listfolder.ListFolders;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.listfolder.FolderedList;
import com.daquv.quvi.service.listfolder.ListFolderScopes;
import com.daquv.quvi.service.listfolder.ListFolderService;
import com.daquv.quvi.service.savedsql.SavedSqlService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Strings;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.RequiredArgsConstructor;

/**
 * Saved SQL 목록의 폴더를 화면 도구로 — 만들기·이름 바꾸기·지우기·넣고 빼기. 폴더는 보는 사람의 것이라(LF-A1) 남의 목록은
 * 그대로다. 모두 quvi 화면의 목록 폴더 문({@code /list-folders/saved-sql})이 부르는 {@link ListFolderService} 를 같은 사람의 범위로
 * 부르고, 쓰기의 답은 그 문처럼 폴더 전체다. 모두 사람에게 물은 뒤 쓴다.
 */
public final class McpSavedSqlFolderTools {

    public static final String CREATE = "CreateSavedSqlFolder";
    public static final String RENAME = "RenameSavedSqlFolder";
    public static final String DELETE = "DeleteSavedSqlFolder";
    public static final String MOVE = "MoveSavedSqlToFolder";

    static final String ARG_NAME = "name";
    static final String ARG_FOLDER_ID = "folderId";
    static final String ARG_ITEM_ID = "itemId";

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private McpSavedSqlFolderTools() {}

    static ListFolderService.Scope scope(ListFolderScopes scopes, String userId, boolean write) {
        return scopes.scopeOf(FolderedList.SAVED_SQL, userId, write);
    }

    static ListFolders.Folder folder(ListFolderService folders, ListFolderScopes scopes, String userId, String folderId) {
        return folders.view(scope(scopes, userId, false)).folders().stream()
                .filter(f -> f.id().equals(folderId)).findFirst()
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
    }

    /** 그 항목이 지금 든 내 폴더의 이름 — 들지 않았으면 null. */
    private static String folderNow(ListFolderService folders, ListFolderScopes scopes, String userId, String itemId) {
        ListFolders all = folders.view(scope(scopes, userId, false)).mutableCopy();
        String now = all.assign().get(itemId);
        return all.folders().stream().filter(f -> f.id().equals(now)).map(ListFolders.Folder::name).findFirst()
                .orElse(null);
    }

    static ObjectNode folderIdProperty(ObjectNode schema, String what) {
        return McpSavedSqlTools.textProperty(schema, ARG_FOLDER_ID, what);
    }

    /** 폴더 만들기. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class CreateTool implements McpScreenTool {

        private final ListFolderService folders;
        private final ListFolderScopes scopes;

        @Override
        public String name() {
            return CREATE;
        }

        @Override
        public String description() {
            return "Use it when the person asks for it. Adds a folder to the person's own Saved SQL list, after the person approves "
                    + "it. Returns all the person's Saved SQL folders.";
        }

        @Override
        public ObjectNode inputSchema() {
            return McpSavedSqlTools.required(McpSavedSqlTools.textProperty(McpSavedSqlTools.schema(), ARG_NAME,
                    "The folder's name."), ARG_NAME);
        }

        @Override
        public boolean writes() {
            return true;
        }

        @Override
        public McpCard question(String userId, Map<String, Object> arguments, McpPersonDecision.Words w) {
            String name = McpSavedSqlTools.quoted(McpSavedSqlTools.text(arguments, ARG_NAME));
            return McpCard.of(w, w.of("내 Saved SQL 목록에 " + name + " 폴더를 만듭니다.",
                    "Creates the folder " + name + " in your Saved SQL list."));
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            return MAPPER.valueToTree(folders.create(scope(scopes, userId, true),
                    McpSavedSqlTools.text(arguments, ARG_NAME)));
        }
    }

    /** 폴더 이름 바꾸기. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class RenameTool implements McpScreenTool {

        private final ListFolderService folders;
        private final ListFolderScopes scopes;

        @Override
        public String name() {
            return RENAME;
        }

        @Override
        public String description() {
            return "Use it when the person asks for it. Renames one of the person's own Saved SQL folders, after the person approves "
                    + "it. Returns all the person's Saved SQL folders.";
        }

        @Override
        public ObjectNode inputSchema() {
            ObjectNode schema = folderIdProperty(McpSavedSqlTools.schema(), "The folder — an id from " + McpSavedSqlTools.LIST
                    + "'s folders.");
            McpSavedSqlTools.textProperty(schema, ARG_NAME, "The folder's new name.");
            return McpSavedSqlTools.required(schema, ARG_FOLDER_ID, ARG_NAME);
        }

        @Override
        public boolean writes() {
            return true;
        }

        @Override
        public McpCard question(String userId, Map<String, Object> arguments, McpPersonDecision.Words w) {
            ListFolders.Folder folder = folder(folders, scopes, userId, McpSavedSqlTools.text(arguments, ARG_FOLDER_ID));
            return McpCard.of(w, w.of("Saved SQL 폴더 " + McpSavedSqlTools.quoted(folder.name()) + " 의 이름을 바꿉니다.",
                            "Renames the Saved SQL folder " + McpSavedSqlTools.quoted(folder.name()) + "."))
                    .change("name", folder.name(), McpSavedSqlTools.text(arguments, ARG_NAME));
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            return MAPPER.valueToTree(folders.rename(scope(scopes, userId, true),
                    McpSavedSqlTools.text(arguments, ARG_FOLDER_ID), McpSavedSqlTools.text(arguments, ARG_NAME)));
        }
    }

    /** 폴더 지우기 — 안의 항목은 폴더 밖으로 나온다. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class DeleteTool implements McpScreenTool {

        private final ListFolderService folders;
        private final ListFolderScopes scopes;

        @Override
        public String name() {
            return DELETE;
        }

        @Override
        public String description() {
            return "Use it when the person asks for it. Deletes one of the person's own Saved SQL folders, after the person approves "
                    + "it. The Saved SQL in it are not deleted; they move out of the folder. Returns all the person's "
                    + "Saved SQL folders.";
        }

        @Override
        public ObjectNode inputSchema() {
            return McpSavedSqlTools.required(folderIdProperty(McpSavedSqlTools.schema(), "The folder — an id from "
                    + McpSavedSqlTools.LIST + "'s folders."), ARG_FOLDER_ID);
        }

        @Override
        public boolean writes() {
            return true;
        }

        @Override
        public McpCard question(String userId, Map<String, Object> arguments, McpPersonDecision.Words w) {
            ListFolders.Folder folder = folder(folders, scopes, userId, McpSavedSqlTools.text(arguments, ARG_FOLDER_ID));
            return McpCard.of(w, w.of("Saved SQL 목록의 " + McpSavedSqlTools.quoted(folder.name()) + " 폴더를 지웁니다.",
                            "Deletes the Saved SQL folder " + McpSavedSqlTools.quoted(folder.name()) + "."))
                    .say(w.of("안에 있던 항목은 지워지지 않고 폴더 밖으로 나옵니다.",
                            "The items in it are not deleted; they move out of the folder."));
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            return MAPPER.valueToTree(folders.delete(scope(scopes, userId, true),
                    McpSavedSqlTools.text(arguments, ARG_FOLDER_ID)));
        }
    }

    /** 항목 하나를 폴더에 넣거나(폴더를 주면) 폴더에서 뺀다(주지 않으면). 남이 올린 공용 항목도 내 폴더에 넣는다. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class MoveTool implements McpScreenTool {

        private final ListFolderService folders;
        private final ListFolderScopes scopes;
        private final SavedSqlService savedSql;

        @Override
        public String name() {
            return MOVE;
        }

        @Override
        public String description() {
            return "Use it when the person asks for it. Puts one Saved SQL the person sees into one of their own folders, or takes it "
                    + "out of its folder when no folder is given, after the person approves it. Nobody else's list "
                    + "changes. Returns all the person's Saved SQL folders.";
        }

        @Override
        public ObjectNode inputSchema() {
            ObjectNode schema = McpSavedSqlTools.textProperty(McpSavedSqlTools.schema(), ARG_ITEM_ID,
                    "The Saved SQL — an `id` from " + McpSavedSqlTools.LIST + ", as text.");
            folderIdProperty(schema, "The folder to put it in; absent to take it out of its folder.");
            return McpSavedSqlTools.required(schema, ARG_ITEM_ID);
        }

        @Override
        public boolean writes() {
            return true;
        }

        @Override
        public McpCard question(String userId, Map<String, Object> arguments, McpPersonDecision.Words w) {
            String itemId = McpSavedSqlTools.text(arguments, ARG_ITEM_ID);
            if (!itemId.matches("[1-9][0-9]{0,17}")) {
                throw new BusinessException(ExceptionMessage.NOT_FOUND);
            }
            String title = McpSavedSqlTools.quoted(
                    McpSavedSqlTools.visible(savedSql, userId, Long.parseLong(itemId)).title());
            String folderId = Strings.blankToNull(McpToolSupport.stringArg(arguments, ARG_FOLDER_ID));
            String to = folderId == null ? null : folder(folders, scopes, userId, folderId).name();
            return McpCard.of(w, to == null
                            ? w.of("Saved SQL " + title + " 을 폴더 밖으로 뺍니다.",
                                    "Takes the Saved SQL " + title + " out of its folder.")
                            : w.of("Saved SQL " + title + " 을 " + McpSavedSqlTools.quoted(to) + " 폴더로 옮깁니다.",
                                    "Moves the Saved SQL " + title + " to the folder " + McpSavedSqlTools.quoted(to)
                                            + "."))
                    .say(w.of("다른 사람의 목록은 바뀌지 않습니다.", "Nobody else's list changes."))
                    .change("folder", folderNow(folders, scopes, userId, itemId), to);
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            return MAPPER.valueToTree(folders.assign(scope(scopes, userId, true),
                    McpSavedSqlTools.text(arguments, ARG_ITEM_ID),
                    Strings.blankToNull(McpToolSupport.stringArg(arguments, ARG_FOLDER_ID))));
        }
    }
}
