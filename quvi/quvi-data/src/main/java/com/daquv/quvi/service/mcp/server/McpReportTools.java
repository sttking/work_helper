package com.daquv.quvi.service.mcp.server;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.daquv.quvi.dto.report.ReportAccessView;
import com.daquv.quvi.dto.report.ReportFolderDto;
import com.daquv.quvi.dto.report.ReportFolderView;
import com.daquv.quvi.dto.report.ReportRefreshPolicy;
import com.daquv.quvi.dto.report.ReportSummaryResponse;
import com.daquv.quvi.entity.DashboardConfig;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.report.DashboardService;
import com.daquv.quvi.service.report.RefreshPolicyStore;
import com.daquv.quvi.service.report.ReportActor;
import com.daquv.quvi.service.report.ReportCrudService;
import com.daquv.quvi.service.report.ReportExportImportService;
import com.daquv.quvi.service.report.ReportFolderService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.RequiredArgsConstructor;

/**
 * 호출한 사람의 보고서를 읽는 일반 도구 — 목록과 한 보고서의 정의. 어느 MCP client 든 같은 데이터 표면에서 같은 사람의 권한으로 부른다.
 * 둘 다 읽기만 하고, 소유자 자리로만 읽는다: 남의 공유 보고서와 운영자의 대리 읽기는 이 도구의 것이 아니다.
 *
 * <p>정의는 보고서 내보내기({@link ReportExportImportService#exportReport})가 만드는 번들 그대로다 — 새 모양을 따로 만들지 않는다.
 * 번들에 없는 공유 범위·폴더·Report Version 머리글만 같은 서비스에서 읽어 얹는다.
 */
public final class McpReportTools {

    public static final String LIST = "ListMyReports";
    public static final String READ = "ReadMyReport";
    public static final String DELETE = "DeleteMyReport";

    static final String ARG_ID = "id";
    static final String ARG_VERSION_ID = "versionId";
    static final String ARG_KEEP_ENDPOINTS = "keepDataEndpoints";

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private McpReportTools() {}

    // 보고서 id 는 sequence 값이라 int 를 넘을 수 있다 — 정수만, 양수만 받는다(잘라 받으면 남의 행을 가리킨다).
    static long positive(Map<String, Object> arguments, String name, String from) {
        Object value = arguments.get(name);
        if (value instanceof Number n && (n instanceof Long || n instanceof Integer || n instanceof Short)
                && n.longValue() > 0) {
            return n.longValue();
        }
        if (value instanceof String s && s.strip().matches("[1-9][0-9]{0,17}")) {
            return Long.parseLong(s.strip());
        }
        throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                "'" + name + "' is required: a positive integer, " + from);
    }

    static boolean present(Map<String, Object> arguments, String name) {
        return arguments.get(name) != null;
    }

    /** 내 보고서 목록 — 자기 것만, 폴더와 대시보드 지정을 곁들여. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class ListTool implements McpScreenTool {

        private final ReportCrudService reports;
        private final ReportFolderService folders;
        private final DashboardService dashboards;

        @Override
        public String name() {
            return LIST;
        }

        @Override
        public String description() {
            return "Reads, without changing anything, the reports the person owns in the Universe they stand in, newest "
                    + "first. Each item has its id, title, createdAt, shareScope (null when personal, \"USERS\" for "
                    + "designated accounts, \"UNIVERSE\" for the whole Universe), the person's own folder it sits in "
                    + "(`folder`, null when none) and whether it is the person's dashboard (`dashboard`). Reports "
                    + "shared to the person by others are not listed. Read one with " + READ + ".";
        }

        @Override
        public ObjectNode inputSchema() {
            ObjectNode schema = MAPPER.createObjectNode().put("type", "object");
            schema.putObject("properties");
            schema.put("additionalProperties", false);
            return schema;
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            List<ReportSummaryResponse> mine = reports.list(ReportActor.owner(userId)).stream()
                    .filter(r -> r.getAccess() != null && r.getAccess().mine()).toList();
            ReportFolderView view = folders.viewOf(userId);
            Long dashboardId = dashboards.getDashboard(userId).map(DashboardConfig::getReportId).orElse(null);
            ArrayNode items = MAPPER.createArrayNode();
            for (ReportSummaryResponse r : mine) {
                ObjectNode item = items.addObject();
                item.put("id", r.getReportId());
                item.put("title", r.getTitle());
                item.put("createdAt", r.getCreatedAt() == null ? null : r.getCreatedAt().toString());
                item.put("shareScope", shareScope(r.getAccess()));
                item.set("folder", folderOf(view, r.getReportId()));
                item.put("dashboard", Objects.equals(dashboardId, r.getReportId()));
            }
            ObjectNode data = MAPPER.createObjectNode();
            data.set("items", items);
            return data;
        }
    }

    /**
     * 한 보고서의 정의 — 보기 파일·dataset 정의와 Saved SQL·파라미터가 든 내보내기 번들({@code bundle}), 공유 범위, 폴더, 대시보드 지정,
     * 자동 갱신 일정, Report Version 머리글. {@code versionId} 를 주면 그 판의 정의도 싣는다.
     */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class ReadTool implements McpScreenTool {

        private final ReportCrudService reports;
        private final ReportExportImportService exports;
        private final ReportFolderService folders;
        private final DashboardService dashboards;
        private final RefreshPolicyStore refreshPolicies;
        // REST 가 쓰는 Spring 의 mapper — Report Version 의 시각이 REST 와 같은 글로 실린다.
        private final ObjectMapper objectMapper;

        @Override
        public String name() {
            return READ;
        }

        @Override
        public String description() {
            return "Reads, without changing anything, the definition of one report the person owns: `bundle` is the "
                    + "report's export — its view file (`report.textFields.templateSource`), its datasets "
                    + "(`report.textFields.datasetsJson`) and the Saved SQL they run with their parameters "
                    + "(`bookmarks`, each named by a `placeholder`), and whether it was the dashboard — then "
                    + "`savedSqlIds` (each placeholder's Saved SQL id, which CreateDataEndpoint takes as `savedSqlId` "
                    + "to make an endpoint from it on the DB Source it was saved on), `shareScope`, the accounts it is shared to "
                    + "(`shareUserIds`, for \"USERS\"), the person's `folder`, `dashboard`, `autoRefresh` (null when the "
                    + "report's auto refresh is off or stopped itself; else `cron`, a 6-field cron in Asia/Seoul or null, "
                    + "`intervalSec`, the seconds between refreshes when there is no cron, and `watched`, the tables whose "
                    + "change it waits for — empty when it refreshes on every schedule), and the heads of its saved "
                    + "definitions (`versions`, newest first). With `" + ARG_VERSION_ID + "` it also returns that "
                    + "version's definition as `version`. The Saved SQL is returned as written, to its owner only: a "
                    + "report the person does not own is refused as one that does not exist. Nothing is run.";
        }

        @Override
        public ObjectNode inputSchema() {
            ObjectNode schema = MAPPER.createObjectNode().put("type", "object");
            ObjectNode properties = schema.putObject("properties");
            properties.putObject(ARG_ID).put("type", "integer").put("minimum", 1)
                    .put("description", "The report to read — an `id` from " + LIST + ".");
            properties.putObject(ARG_VERSION_ID).put("type", "integer").put("minimum", 1)
                    .put("description", "A saved definition of that report — an `id` from the `versions` this tool "
                            + "returned. When absent, no version's definition is returned.");
            schema.putArray("required").add(ARG_ID);
            schema.put("additionalProperties", false);
            return schema;
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            long id = positive(arguments, ARG_ID, "an `id` from " + LIST);
            ReportActor actor = ReportActor.owner(userId);
            // 번들이 소유자 문을 먼저 지난다 — 남의 것·없는 것은 여기서 같은 거절이 되어 아래가 아무것도 읽지 않는다.
            ReportExportImportService.OwnerExport export = exports.exportForOwner(id, userId);
            Map<String, Object> bundle = export.bundle();
            ReportAccessView access = reports.list(actor).stream()
                    .filter(r -> Objects.equals(r.getReportId(), id)).map(ReportSummaryResponse::getAccess)
                    .findFirst().orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
            ObjectNode data = MAPPER.createObjectNode();
            data.set("bundle", objectMapper.valueToTree(bundle));
            data.set("savedSqlIds", objectMapper.valueToTree(export.savedSqlIds()));
            data.put("shareScope", shareScope(access));
            data.set("shareUserIds", objectMapper.valueToTree(reports.shareTargets(id, actor)));
            data.set("folder", folderOf(folders.viewOf(userId), id));
            data.put("dashboard", dashboards.getDashboard(userId)
                    .map(d -> Objects.equals(d.getReportId(), id)).orElse(false));
            data.set("autoRefresh", autoRefresh(refreshPolicies, refreshPolicies.readReportPolicy(id)));
            data.set("versions", objectMapper.valueToTree(reports.versions(id, actor)));
            if (present(arguments, ARG_VERSION_ID)) {
                long versionId = positive(arguments, ARG_VERSION_ID, "an `id` from `versions`");
                data.set("version", objectMapper.valueToTree(reports.version(id, versionId, actor)));
            }
            return data;
        }
    }

    // 스스로 멈춘 갱신은 꺼진 것이다 — 주인이 다시 켜기 전에는 돌지 않는다. cron 이 있으면 주기는 쓰이지 않는다.
    private static JsonNode autoRefresh(RefreshPolicyStore refreshPolicies, ReportRefreshPolicy policy) {
        if (!policy.isEnabled() || policy.isSuspended()) {
            return MAPPER.nullNode();
        }
        String cron = policy.getCron() == null || policy.getCron().isBlank() ? null : policy.getCron().strip();
        ObjectNode out = MAPPER.createObjectNode();
        out.put("cron", cron);
        if (cron == null) {
            out.put("intervalSec", refreshPolicies.effectiveIntervalSec(policy));
        } else {
            out.putNull("intervalSec");
        }
        out.set("watched", MAPPER.valueToTree(policy.probeTables()));
        return out;
    }

    /**
     * 내 보고서 하나를 지운다 — 사람이 승인한 뒤에만, 소유자 자리로만. 지우는 사슬은 보고서 화면의 삭제와 같고, {@code keepDataEndpoints}
     * 면 이 보고서만 끼운 Data Endpoint 를 남긴다(옮긴 앱이 그것을 아직 부른다).
     */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class DeleteTool implements McpScreenTool {

        private final ReportCrudService reports;

        @Override
        public String name() {
            return DELETE;
        }

        @Override
        public String description() {
            return "Deletes one report the person owns, after the person approves it — as deleting it on the report screen "
                    + "does: its datasets' Saved SQL, its saved definitions and its dashboard setting go with it, and so do "
                    + "the Data Endpoints only this report embeds, unless `" + ARG_KEEP_ENDPOINTS + "` is true (something "
                    + "else, such as an app made from the report, still calls them). A report the person does not own "
                    + "is refused as one that does not exist. It cannot be undone.";
        }

        @Override
        public ObjectNode inputSchema() {
            ObjectNode schema = MAPPER.createObjectNode().put("type", "object");
            ObjectNode properties = schema.putObject("properties");
            properties.putObject(ARG_ID).put("type", "integer").put("minimum", 1)
                    .put("description", "The report to delete — an `id` from " + LIST + ".");
            properties.putObject(ARG_KEEP_ENDPOINTS).put("type", "boolean")
                    .put("description", "Keep the Data Endpoints only this report embeds. Absent: false.");
            schema.putArray("required").add(ARG_ID);
            schema.put("additionalProperties", false);
            return schema;
        }

        @Override
        public boolean writes() {
            return true;
        }

        @Override
        public McpCard question(String userId, Map<String, Object> arguments, McpPersonDecision.Words w) {
            String title = McpSavedSqlTools.quoted(own(reports, userId, positive(arguments, ARG_ID, "an `id` from " + LIST))
                    .getTitle());
            boolean keep = Boolean.TRUE.equals(arguments.get(ARG_KEEP_ENDPOINTS));
            McpCard card = McpCard.of(w, w.of("보고서 " + title + " 를 지웁니다.", "Deletes the report " + title + "."))
                    .warn(w.of("되돌릴 수 없습니다.", "It cannot be undone."));
            return keep ? card.say(w.of("이 보고서에 끼운 Data Endpoint 는 남깁니다.", "The Data Endpoints it embeds are kept."))
                    : card.warn(w.of("이 보고서만 끼운 Data Endpoint 도 함께 지워집니다.",
                            "The Data Endpoints only it embeds are deleted with it."));
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            long id = positive(arguments, ARG_ID, "an `id` from " + LIST);
            own(reports, userId, id);
            boolean keep = Boolean.TRUE.equals(arguments.get(ARG_KEEP_ENDPOINTS));
            reports.delete(id, ReportActor.owner(userId), keep);
            ObjectNode data = MAPPER.createObjectNode();
            data.put("deleted", id);
            data.put(ARG_KEEP_ENDPOINTS, keep);
            return data;
        }
    }

    // 소유자 자리로만 — 운영자가 대신 고칠 수 있는 남의 보고서도 이 문에서는 없는 것이다.
    private static ReportSummaryResponse own(ReportCrudService reports, String userId, long id) {
        return reports.list(ReportActor.owner(userId)).stream()
                .filter(r -> Objects.equals(r.getReportId(), id) && r.getAccess() != null && r.getAccess().mine())
                .findFirst().orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
    }

    // 개인이면 null — 목록의 shareScope 와 같은 글이다.
    private static String shareScope(ReportAccessView access) {
        return access.shared() ? access.shareScope() : null;
    }

    // 폴더는 보는 사람의 것이다 — 이 사람 폴더 안에 있으면 {id, name}, 없으면 null.
    private static JsonNode folderOf(ReportFolderView view, Long reportId) {
        String folderId = view.getAssign().get(String.valueOf(reportId));
        if (folderId == null) {
            return MAPPER.nullNode();
        }
        for (ReportFolderDto folder : view.getFolders()) {
            if (folderId.equals(folder.getId())) {
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("id", folder.getId());
                out.put("name", folder.getName());
                return MAPPER.valueToTree(out);
            }
        }
        return MAPPER.nullNode();
    }
}
