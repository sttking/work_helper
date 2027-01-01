package com.daquv.quvi.service.mcp.server;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.daquv.quvi.dto.dbbrowse.DbBrowseSourceDto;
import com.daquv.quvi.dto.dbbrowse.SqlQueryResultDto;
import com.daquv.quvi.dto.listfolder.ListFolders;
import com.daquv.quvi.dto.savedsql.SavedSqlResponse;
import com.daquv.quvi.dto.savedsql.SavedSqlSaveRequest;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.listfolder.FolderedList;
import com.daquv.quvi.service.listfolder.ListFolderScopes;
import com.daquv.quvi.service.listfolder.ListFolderService;
import com.daquv.quvi.service.savedsql.SavedSqlService;
import com.daquv.quvi.service.sl.SemanticAccessRuleService;
import com.daquv.quvi.service.universe.UniverseShareGate;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Strings;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.RequiredArgsConstructor;

/**
 * DB 화면의 Saved SQL 을 화면 도구로 — 목록·열기(실행)·이름 초안은 읽기, 저장·고치기·공유·해제·삭제는 사람에게 물은 뒤 쓰는 도구다.
 * 모두 quvi 화면의 {@code /saved-sql} 이 부르는 {@link SavedSqlService} 를 같은 사람으로 부른다 — 누가 무엇을 고칠 수 있는지와
 * 거절은 그 서비스가 정한다.
 *
 * <p>소스를 고르는 인자가 없다(MSF-SC2). 저장은 화면이 지목한 소스 없이 서버가 좌표를 정하는 길(그 Universe 의 소스가 하나면 그것,
 * 아니면 문장이 읽는 Semantic Table 의 소스)이고, 실행은 그 저장물이 박은 좌표다(CR-I21) — 그 좌표는 quvi-data 의 것이지 부른 쪽의
 * 인자가 아니다.
 */
public final class McpSavedSqlTools {

    public static final String LIST = "ListSavedSql";
    public static final String RUN = "RunSavedSql";
    public static final String SAVE = "SaveSql";
    public static final String UPDATE = "UpdateSavedSql";
    public static final String SHARE = "ShareSavedSql";
    public static final String UNSHARE = "UnshareSavedSql";
    public static final String DELETE = "DeleteSavedSql";

    static final String ARG_ID = "id";
    static final String ARG_TITLE = "title";
    static final String ARG_SQL = "sql";
    static final String ARG_LIMIT = "limit";
    static final String ARG_WORKFLOW_ID = "workflowId";
    static final String ARG_SQL_EDITED = "sqlEdited";
    static final String ARG_INDEX = "index";

    /** 열기가 돌리지 않은 까닭 — 화면이 그 사람의 언어로 말한다. */
    static final String NOT_RUN_SOURCE_GONE = "sourceGone";
    static final String NOT_RUN_SOURCE_UNKNOWN = "sourceUnknown";

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private McpSavedSqlTools() {}

    // ── 인자 ────────────────────────────────────────────────────────────────

    static ObjectNode schema() {
        ObjectNode schema = MAPPER.createObjectNode().put("type", "object");
        schema.putObject("properties");
        schema.put("additionalProperties", false);
        return schema;
    }

    static ObjectNode idProperty(ObjectNode schema, String what) {
        ((ObjectNode) schema.get("properties")).putObject(ARG_ID).put("type", "integer").put("minimum", 1)
                .put("description", what);
        return schema;
    }

    static ObjectNode textProperty(ObjectNode schema, String name, String what) {
        ((ObjectNode) schema.get("properties")).putObject(name).put("type", "string").put("description", what);
        return schema;
    }

    static ObjectNode required(ObjectNode schema, String... names) {
        ArrayNode required = schema.putArray("required");
        for (String name : names) {
            required.add(name);
        }
        return schema;
    }

    // 저장물 id 는 sequence 값이라 int 를 넘을 수 있다 — 정수만, 양수만 받는다(잘라 받으면 남의 행을 가리킨다).
    static long id(Map<String, Object> arguments) {
        Object value = arguments.get(ARG_ID);
        if (value instanceof Number n && (n instanceof Long || n instanceof Integer || n instanceof Short)
                && n.longValue() > 0) {
            return n.longValue();
        }
        if (value instanceof String s && s.strip().matches("[1-9][0-9]{0,17}")) {
            return Long.parseLong(s.strip());
        }
        throw new BusinessException(ExceptionMessage.INVALID_INPUT, "'" + ARG_ID + "' is required: a Saved SQL id from "
                + LIST);
    }

    static String text(Map<String, Object> arguments, String name) {
        String value = Strings.blankToNull(McpToolSupport.stringArg(arguments, name));
        if (value == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "'" + name + "' is required");
        }
        return value;
    }

    static Integer optionalInt(Map<String, Object> arguments, String name) {
        McpToolSupport.IntArg parsed = McpToolSupport.intArg(arguments, name);
        if (parsed.error() != null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, parsed.error());
        }
        return parsed.value();
    }

    // ── 목록에서 찾기 ────────────────────────────────────────────────────────

    /** 이 사람의 목록에 보이는 것 — 목록과 같은 계산이라 남의 개인 저장물은 없는 것과 같다. */
    static SavedSqlResponse visible(SavedSqlService savedSql, String userId, long id) {
        return savedSql.list(userId).stream().filter(item -> Objects.equals(item.id(), id)).findFirst()
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
    }

    /** 소유자만 고치고 지운다 — 남의 공유물은 서비스가 거절하는 그대로 없는 것이다. */
    static SavedSqlResponse own(SavedSqlService savedSql, String userId, long id) {
        SavedSqlResponse item = visible(savedSql, userId, id);
        if (!item.mine()) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND);
        }
        return item;
    }

    // 좌표는 결과에 싣지 않는다 — 화면에는 소스를 고를 자리가 없고, 실행은 RunSavedSql 이 그 좌표로 한다.
    static ObjectNode item(SavedSqlResponse item) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("id", item.id());
        node.put("title", item.title());
        node.put("sql", item.sql());
        node.put("shared", item.shared());
        node.put("mine", item.mine());
        // 남의 공유물에만 선다 — 누가 올렸는지(보일 이름)다.
        node.put("sharedBy", item.ownerName());
        node.put("createdAt", item.createdAt() == null ? null : item.createdAt().toString());
        node.put("updatedAt", item.updatedAt() == null ? null : item.updatedAt().toString());
        return node;
    }

    static String quoted(String value) {
        return "'" + value + "'";
    }

    // ── 읽기 ────────────────────────────────────────────────────────────────

    /** 목록 모달의 Saved SQL 탭 — 항목과 그 사람의 폴더, 그 사람이 공유를 열 수 있는지, 그 Universe 가 행 권한을 쓰는지. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class ListTool implements McpScreenTool {

        private final SavedSqlService savedSql;
        private final ListFolderService folders;
        private final ListFolderScopes scopes;
        private final UniverseShareGate shareGate;
        private final SettingService settingService;
        private final SemanticAccessRuleService accessRules;

        @Override
        public String name() {
            return LIST;
        }

        @Override
        public String description() {
            return "Use it when the person asks about their Saved SQL. Lists the Saved SQL the person sees in the Universe they stand in — their own "
                    + "and those shared to it, shared first — with the person's own folders for that list and whether "
                    + "they may share, and whether that Universe uses Access Rules (opening a Saved SQL then gives each "
                    + "person their own rows). `folders` is null when the folders could not be read.";
        }

        @Override
        public ObjectNode inputSchema() {
            return schema();
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            ObjectNode data = MAPPER.createObjectNode();
            ArrayNode items = data.putArray("items");
            savedSql.list(userId).forEach(item -> items.add(item(item)));
            // 폴더를 못 읽어도 목록은 선다 — quvi 화면도 폴더 없이 그리고 그렇다고 알린다.
            try {
                ListFolders view = folders.view(scopes.scopeOf(FolderedList.SAVED_SQL, userId, false));
                data.set("folders", MAPPER.valueToTree(view));
            } catch (BusinessException e) {
                data.putNull("folders");
            }
            data.put("mayShare", shareGate.isSharer(userId));
            // 규칙이 있다는 것만 — 내용은 싣지 않는다. 화면은 이것으로 목록 위 안내를 띄운다.
            Long universeId = settingService.universeIdOf(userId);
            data.put("accessRulesInUse", universeId != null && accessRules.hasRulesInUniverse(universeId));
            return data;
        }
    }

    /** 목록에서 연 항목을 그 저장물의 좌표에서 돌린다(CR-I21) — 편집기의 실행과 같은 관문이다. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class RunTool implements McpScreenTool {

        private final SavedSqlService savedSql;
        private final DbBrowseService dbBrowse;

        @Override
        public String name() {
            return RUN;
        }

        @Override
        public String description() {
            return "For the web screen only. Runs one Saved SQL the person sees, as it is stored, on the DB Source it was "
                    + "saved on, within the person's own Access Rules and Masking — the SQL editor's run. When that DB Source "
                    + "is no longer in the person's Universe, or none was recorded and the Universe does not have exactly "
                    + "one, nothing runs: `ran` is false and `notRun` says which (with `savedOn`, the DB Source it was saved "
                    + "on, when that is the reason).";
        }

        @Override
        public ObjectNode inputSchema() {
            ObjectNode schema = idProperty(schema(), "The Saved SQL to run — an `id` from " + LIST + ".");
            ((ObjectNode) schema.get("properties")).putObject(ARG_LIMIT).put("type", "integer").put("minimum", 1)
                    .put("description", "The most rows to return; the SQL editor's limit when absent.");
            return required(schema, ARG_ID);
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            SavedSqlResponse item = visible(savedSql, userId, id(arguments));
            Integer limit = optionalInt(arguments, ARG_LIMIT);
            // quvi 화면의 열기와 같은 표다 — 좌표가 이 사람 Universe 의 소스면 거기서, 좌표가 없으면 그 Universe 의 소스가 하나일
            // 때만 그것에서. 어느 쪽도 아니면 돌리지 않는다: 다른 소스로 내려가면 같은 저장물이 다른 DB 에서 돈다.
            List<DbBrowseSourceDto> sources = dbBrowse.listSources(userId);
            Long coordinate = item.universeSourceId();
            ObjectNode data = MAPPER.createObjectNode();
            if (coordinate != null && sources.stream().noneMatch(s -> coordinate.equals(s.universeSourceId()))) {
                // 그 소스는 이제 이 사람의 목록에 없다 — 화면이 무엇이 빠졌는지 말할 수 있게 좌표만 싣는다(이름은 그 Universe 밖의 것이다).
                return data.put("ran", false).put("notRun", NOT_RUN_SOURCE_GONE).put("savedOn", coordinate);
            }
            if (coordinate == null && sources.size() != 1) {
                return data.put("ran", false).put("notRun", NOT_RUN_SOURCE_UNKNOWN);
            }
            Long source = coordinate != null ? coordinate : sources.get(0).universeSourceId();
            SqlQueryResultDto result = dbBrowse.query(userId, source, item.sql(), limit);
            data.put("ran", true);
            // 행에는 DB 의 날짜·시각 값이 그대로 실린다 — java.time 을 쓰는 mapper 로 옮긴다.
            data.setAll((ObjectNode) JsonMappers.DATE_AS_STRING.valueToTree(result));
            return data;
        }
    }

    // ── 쓰기 ────────────────────────────────────────────────────────────────

    /** SQL 편집기의 저장 — 이름과 문장, 그 문장이 나온 답. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class SaveTool implements McpScreenTool {

        private final SavedSqlService savedSql;

        @Override
        public String name() {
            return SAVE;
        }

        @Override
        public String description() {
            return "Use it when the person asks to keep a statement. Saves it to the person's Saved SQL under a name, after the "
                    + "person approves it. Its DB Source is the one this server derives from the statement; there is no argument "
                    + "to pick one.";
        }

        @Override
        public ObjectNode inputSchema() {
            ObjectNode schema = textProperty(schema(), ARG_TITLE, "The name it is listed under.");
            textProperty(schema, ARG_SQL, "The SQL as written in the editor.");
            textProperty(schema, ARG_WORKFLOW_ID, "The person's own answer the SQL came from, if any.");
            ObjectNode properties = (ObjectNode) schema.get("properties");
            properties.putObject(ARG_INDEX).put("type", "integer").put("minimum", 0)
                    .put("description", "Which SQL of that answer.");
            properties.putObject(ARG_SQL_EDITED).put("type", "boolean")
                    .put("description", "Whether the answer's SQL was edited before saving.");
            return required(schema, ARG_TITLE, ARG_SQL);
        }

        @Override
        public boolean writes() {
            return true;
        }

        @Override
        public McpCard question(String userId, Map<String, Object> arguments, McpPersonDecision.Words w) {
            String title = text(arguments, ARG_TITLE);
            return McpCard.of(w, w.of("SQL 을 " + quoted(title) + " 이름으로 Saved SQL 에 저장합니다.",
                            "Saves the SQL as " + quoted(title) + " in your Saved SQL."))
                    .say(w.of("저장하면 목록에서 다시 열 수 있습니다.", "You can open it again from the list."))
                    .text("SQL", text(arguments, ARG_SQL));
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            SavedSqlSaveRequest request = new SavedSqlSaveRequest(text(arguments, ARG_TITLE), text(arguments, ARG_SQL),
                    Strings.blankToNull(McpToolSupport.stringArg(arguments, ARG_WORKFLOW_ID)),
                    optionalInt(arguments, ARG_INDEX), Boolean.TRUE.equals(arguments.get(ARG_SQL_EDITED)), null);
            return item(savedSql.save(request, userId));
        }
    }

    /** 이름 바꾸기와 문장 고치기 — 서비스는 둘을 한 요청으로 받는다. 좌표는 바뀌지 않는다. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class UpdateTool implements McpScreenTool {

        private final SavedSqlService savedSql;

        @Override
        public String name() {
            return UPDATE;
        }

        @Override
        public String description() {
            return "Use it when the person asks for it. Renames one of the person's own Saved SQL, or replaces its SQL, after the "
                    + "person approves it. Its DB Source does not change.";
        }

        @Override
        public ObjectNode inputSchema() {
            ObjectNode schema = idProperty(schema(), "The person's own Saved SQL to change — an `id` from " + LIST + ".");
            textProperty(schema, ARG_TITLE, "The name, new or unchanged.");
            textProperty(schema, ARG_SQL, "The SQL, new or unchanged.");
            return required(schema, ARG_ID, ARG_TITLE, ARG_SQL);
        }

        @Override
        public boolean writes() {
            return true;
        }

        @Override
        public McpCard question(String userId, Map<String, Object> arguments, McpPersonDecision.Words w) {
            SavedSqlResponse item = own(savedSql, userId, id(arguments));
            String title = text(arguments, ARG_TITLE);
            String sql = text(arguments, ARG_SQL);
            boolean renamed = !title.equals(item.title());
            boolean edited = !sql.strip().equals(item.sql() == null ? "" : item.sql().strip());
            McpCard card = McpCard.of(w, renamed && !edited
                    ? w.of("Saved SQL " + quoted(item.title()) + " 의 이름을 바꿉니다.",
                            "Renames the Saved SQL " + quoted(item.title()) + ".")
                    : w.of("Saved SQL " + quoted(item.title()) + " 의 SQL 을 새 SQL 로 바꿉니다.",
                            "Replaces the SQL of the Saved SQL " + quoted(item.title()) + "."));
            if (renamed) {
                card.change("name", item.title(), title);
            }
            if (renamed && !edited) {
                return card;
            }
            return card.change("sql", item.sql(), sql)
                    .say(item.shared() ? w.of("이 Universe 에 공유 중이라 모든 사람에게 바뀐 SQL 이 보입니다.",
                            "It is shared with this Universe, so everyone gets the new SQL.") : null)
                    .warn(w.of("지금 저장된 SQL 은 되돌릴 수 없습니다.", "The SQL saved now cannot be brought back."));
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            return item(savedSql.update(id(arguments),
                    new SavedSqlSaveRequest(text(arguments, ARG_TITLE), text(arguments, ARG_SQL), null, null, null, null),
                    userId));
        }
    }

    /** 이 Universe 에 연다 — 운영자가 자기 것만(CR-I22). */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class ShareTool implements McpScreenTool {

        private final SavedSqlService savedSql;

        @Override
        public String name() {
            return SHARE;
        }

        @Override
        public String description() {
            return "Use it when the person asks to share. Shares one of the person's own Saved SQL with everyone in their Universe, "
                    + "after the person approves it. Only an operator may share; editing and deleting stay the owner's.";
        }

        @Override
        public ObjectNode inputSchema() {
            return required(idProperty(schema(), "The person's own Saved SQL to share — an `id` from " + LIST + "."),
                    ARG_ID);
        }

        @Override
        public boolean writes() {
            return true;
        }

        @Override
        public McpCard question(String userId, Map<String, Object> arguments, McpPersonDecision.Words w) {
            SavedSqlResponse item = own(savedSql, userId, id(arguments));
            return McpCard.of(w, w.of("Saved SQL " + quoted(item.title()) + " 을 이 Universe 에 공유합니다.",
                            "Shares the Saved SQL " + quoted(item.title()) + " with this Universe."))
                    .say(w.of("이 Universe 의 모든 사람 목록에 보이고, 고치고 지우는 것은 그대로 소유자만 할 수 있습니다.",
                            "It shows in the list of everyone in this Universe; only its owner can still edit or "
                                    + "delete it."))
                    .change("shared", item.shared(), true);
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            return item(savedSql.share(id(arguments), userId));
        }
    }

    /** 공용 목록에서 내린다 — 소유자, 또는 그 Universe 의 운영자. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class UnshareTool implements McpScreenTool {

        private final SavedSqlService savedSql;

        @Override
        public String name() {
            return UNSHARE;
        }

        @Override
        public String description() {
            return "Use it when the person asks to stop sharing. Takes a shared Saved SQL off the Universe's list, after the person approves "
                    + "it: its owner or an operator of that Universe may. It stays its owner's.";
        }

        @Override
        public ObjectNode inputSchema() {
            return required(idProperty(schema(), "The shared Saved SQL — an `id` from " + LIST + "."), ARG_ID);
        }

        @Override
        public boolean writes() {
            return true;
        }

        @Override
        public McpCard question(String userId, Map<String, Object> arguments, McpPersonDecision.Words w) {
            SavedSqlResponse item = visible(savedSql, userId, id(arguments));
            return McpCard.of(w, w.of("Saved SQL " + quoted(item.title()) + " 의 공유를 해제합니다.",
                            "Unshares the Saved SQL " + quoted(item.title()) + "."))
                    .say(w.of("이 Universe 의 다른 사용자 목록에서 사라집니다.",
                            "It disappears from the lists of other users in this Universe."))
                    .change("shared", item.shared(), false);
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            return item(savedSql.unshare(id(arguments), userId));
        }
    }

    /** 지운다 — 소유자만. 되돌릴 수 없다. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class DeleteTool implements McpScreenTool {

        private final SavedSqlService savedSql;

        @Override
        public String name() {
            return DELETE;
        }

        @Override
        public String description() {
            return "Use it when the person asks to delete it. Deletes one of the person's own Saved SQL, after the person approves it. It "
                    + "cannot be undone.";
        }

        @Override
        public ObjectNode inputSchema() {
            return required(idProperty(schema(), "The person's own Saved SQL to delete — an `id` from " + LIST + "."),
                    ARG_ID);
        }

        @Override
        public boolean writes() {
            return true;
        }

        @Override
        public McpCard question(String userId, Map<String, Object> arguments, McpPersonDecision.Words w) {
            SavedSqlResponse item = own(savedSql, userId, id(arguments));
            return McpCard.of(w, w.of("Saved SQL " + quoted(item.title()) + " 항목을 삭제합니다.",
                            "Deletes the Saved SQL " + quoted(item.title()) + "."))
                    .warn(w.of("되돌릴 수 없습니다.", "It cannot be undone."))
                    .text("SQL", item.sql());
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            long id = id(arguments);
            savedSql.delete(id, userId);
            return MAPPER.createObjectNode().put("id", id).put("deleted", true);
        }
    }
}
