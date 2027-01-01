package com.daquv.quviagent.runtime.tool.canvas;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.apps.AppDataShares;
import com.daquv.quviagent.apps.AppIcons;
import com.daquv.quviagent.apps.AppSaves;
import com.daquv.quviagent.apps.DeploymentReads;
import com.daquv.quviagent.areas.AreaSupport;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.runtime.tool.apps.ImportAppTool;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.Words;
import com.daquv.quviagent.workspace.CanvasPages;
import com.daquv.quviagent.workspace.Workspace;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.extern.slf4j.Slf4j;

/**
 * SaveAsApp — Canvas 의 초안(작업 공간의 HTML 페이지)을 이 턴을 연 사람의 앱으로 저장한다. 판정과 쓰기는 {@link AppSaves} 가
 * 하고(Canvas 의 저장 단추와 같은 길), 이 도구는 초안을 읽어 건네고 확인 카드를 세운다. 카드를 사람이 승인할 때만 쓴다.
 */
@Slf4j
public final class SaveAsAppTool implements ToolHandler {

    public static final String NAME = "SaveAsApp";

    private final Workspace files;
    private final String userId;
    private final String sessionId;
    private final AppSaves saves;
    private final ToolGate gate;

    /** @param userId 그 턴을 연 계정 — 앱의 주인이 된다 */
    public SaveAsAppTool(Workspace files, String userId, String sessionId, AppSaves saves,
                         ToolGate gate) {
        this.files = files;
        this.userId = userId;
        this.sessionId = sessionId;
        this.saves = saves;
        this.gate = gate;
    }

    public static ToolDefinition definition() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("id", Map.of("type", "string", "pattern", "^[A-Za-z0-9_][A-Za-z0-9_-]{0,63}$", "description",
                "The app's address word — its name in the web address (/app/<id>). 1-64 letters, digits, '_' or '-'. "
                        + "Ask the user when they gave none; a word another app already holds is refused"));
        properties.put("name", Map.of("type", "string", "maxLength", 255, "description", "The name shown in the list of "
                + "apps"));
        properties.put("icon", Map.of("type", "string", "enum", AppIcons.NAMES, "description", "The picture beside the "
                + "app's name wherever it is listed: the one that says what the app is about (meal claims: utensils, a "
                + "seminar: presentation, sales figures: chart-column). Choose it yourself, without asking. Required for a "
                + "new app; left out, an existing app keeps its own"));
        properties.put("page", Map.of("type", "string", "pattern", "\\.html?$", "description", "The draft's entry file, as "
                + "ls shows it (under outputs/). When the user means the page they have open, LoadFromCanvas names it"));
        properties.put("visibility", Map.of("type", "string", "enum", List.of("PERSONAL", "USERS", "GROUPS", "ALL"),
                "description", "Who may read the saved app. Left out: a new app is PERSONAL (only the owner) and an "
                        + "existing app keeps its range. USERS needs sharedWith; GROUPS needs sharedWithGroups; ALL "
                        + "(everyone on this deployment) is for operators only. Sharing widens reading only — others "
                        + "copy the app to change it"));
        properties.put("sharedWith", Map.of("type", "array", "items", Map.of("type", "string"), "description",
                "For USERS: every account that may read it (the list replaces the old one)"));
        properties.put("sharedWithGroups", Map.of("type", "array", "items", Map.of("type", "string"), "description",
                "For GROUPS: the ids, as text, of the Groups whose members may read it (the list replaces the old one). "
                        + "The user may pick only Groups they belong to; an operator may pick any Group"));
        properties.put("tools", Map.of("type", "object", "additionalProperties",
                Map.of("type", "array", "items", Map.of("type", "string")), "description", "The MCP tools the draft's code "
                + "calls, as {server name: [tool names]} — the name the server gives itself (quvi-data for the data "
                + "tools; " + DeploymentReads.SERVER + " for ReadUsage, this deployment's own). The app can call nothing else; each name stands once, at most 200. It must match the "
                + "draft: a tool the draft calls by a literal name and the list leaves out is refused, and so is a tool "
                + "the list names that the draft never mentions. Leave it out for a draft that calls no tool; "
                + "left out over an app the user already owns, that app keeps those of its tools the draft still names"));
        properties.put("dataEndpoints", Map.of("type", "array", "items", Map.of("type", "string"), "maxItems", 200,
                "description", "The endpointIds the app may call with CallDataEndpoint or ReadDataEndpoint; its host "
                        + "refuses any other (the list replaces the old one, so name every one the app calls). Left out, an "
                        + "existing app keeps its list and a new app has none; with none, or an empty list, the app is not "
                        + "held to a list. An app made from a report has a list: when the draft reads one more Data "
                        + "Endpoint, give the whole list with it — a save whose draft names an id outside the list is "
                        + "refused with the ids"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of("id", "name", "page"));
        schema.put("properties", properties);
        return ToolDefinition.builder()
                .name(NAME)
                .description("Saves an HTML draft from outputs/ as the user's own app, so it stands in their list of "
                        + "apps, can be set as the first screen that opens at sign-in, and can be shared (reading only). A draft in the "
                        + "Canvas is not an app until this runs. Call it only when the user asks to save or keep the "
                        + "draft, never on your own — it puts up a confirmation card showing the address, who reads it, "
                        + "the tools the app may call and its list of Data Endpoints, and saves only when the user approves it "
                        + "(CONFIRMATION_REJECTED: they declined, nothing saved — do not call again unless they ask). "
                        + "An address the user already owns is saved over: that app's screen is replaced by the draft; "
                        + "an address held by anyone else is refused. The draft's whole folder is saved, as text only "
                        + "(at most 200 files, 10 MB; no images or other binary files — inline them as data URIs or "
                        + "SVG), with the entry file as the app's index.html. The app runs in a sandbox with no network, "
                        + "so a draft that loads a script, stylesheet, image or data from an outside address is refused "
                        + "with the references named — put it in the draft. Returns id, name, created, visibility, "
                        + "fileCount, address; shareRefused when it was saved but could not be opened to the range asked")
                .parameters(schema)
                .build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        if (userId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                    "No person opened this turn, so nothing is saved as their app.");
        }
        String id = text(arguments, "id");
        String name = text(arguments, "name");
        String page = text(arguments, "page");
        if (id == null || name == null || page == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'id' (the address word), 'name' and 'page' (the draft's "
                    + "entry file under outputs/) are required");
        }
        AppSaves.Plan plan;
        try {
            String entry = CanvasPages.entryOf(page);
            Map<String, byte[]> folder = CanvasPages.draftFiles(files, userId, sessionId, entry);
            if (folder.isEmpty()) {
                return ToolResponse.error(ToolResponse.FILE_NOT_FOUND,
                        "'" + page + "' is not under outputs/ — write it with Bash first, and take the name from ls.");
            }
            String entryName = entry.substring(entry.lastIndexOf('/') + 1);
            plan = saves.plan(userId, new AppSaves.Request(id, name, text(arguments, "visibility"),
                    strings(arguments.get("sharedWith")), strings(arguments.get("sharedWithGroups")),
                    tools(arguments.get("tools")), dataEndpoints(arguments.get("dataEndpoints")),
                    text(arguments, "icon")),
                    AppSaves.asBundle(entryName, folder));
        } catch (AppSaves.Rejected e) {
            return ToolResponse.error(code(e), e.getMessage());
        } catch (IllegalArgumentException e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, e.getMessage());
        } catch (IOException e) {
            log.warn("SaveAsApp '{}' failed to read the draft: {}", page, e.toString());
            return ToolResponse.error(ToolResponse.FILE_READ_ERROR, "Could not read '" + page + "': " + files.failureReason(e));
        }
        if (plan.icon() == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "The app has no icon yet — call again with 'icon', the one that says what the app is about.");
        }
        return gate.confirmThenWrite(control, toolCallId, NAME, card(plan, saves.dataPlan(plan, gate)), secrets -> {
            try {
                // 카드가 기다리는 사이에 바뀐 공유를 되돌리지 않게 지금 것으로 다시 잰다.
                AppDataShares.Plan dataPlan = saves.dataPlan(plan, gate);
                AppSaves.Saved saved = saves.commit(plan);
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("id", saved.id());
                data.put("name", saved.name());
                data.put("created", saved.created());
                data.put("visibility", saved.visibility());
                data.put("fileCount", saved.fileCount());
                data.put("address", saved.address());
                if (saved.shareRefused() != null) {
                    data.put("shareRefused", saved.shareRefused());
                } else {
                    putData(data, saves.shareData(dataPlan, gate));
                }
                return ToolResponse.success(data);
            } catch (AppSaves.Rejected e) {
                return ToolResponse.error(code(e), e.getMessage());
            } catch (RuntimeException e) {
                log.warn("SaveAsApp '{}' could not be written: {}", id, e.toString());
                return ToolResponse.error(ToolResponse.INTERNAL_ERROR, "The app could not be written. Nothing was saved.");
            }
        });
    }

    private static void putData(Map<String, Object> data, AppDataShares.Outcome shared) {
        if (!shared.dataEndpointsShared().isEmpty()) {
            data.put("dataEndpointsShared", shared.dataEndpointsShared());
        }
        if (!shared.dataEndpointsNarrowed().isEmpty()) {
            data.put("dataEndpointsNarrowed", shared.dataEndpointsNarrowed());
        }
        if (!shared.dataEndpointsNotShared().isEmpty()) {
            data.put("dataEndpointsNotShared", shared.dataEndpointsNotShared());
        }
        if (shared.next() != null) {
            data.put("next", shared.next());
        }
    }

    // 사람이 읽는 카드 — 앱이 사람의 권한으로 무엇을 부를 수 있는지가 이 확인이 막는 것이다.
    private static ConfirmCard card(AppSaves.Plan plan, AppDataShares.Plan data) {
        List<String> says = new ArrayList<>();
        says.add(plan.replaces() ? Words.say("card.app.saveOver", "name", plan.currentName())
                : Words.say("card.app.saveNew"));
        says.add(Words.say("card.app.savedFiles", "count", plan.fileCount(), "bytes", plan.totalBytes()));
        String address = "/app/" + plan.id();
        List<ConfirmCard.Change> rows = new ArrayList<>();
        rows.add(row("app.address", plan.replaces() ? address : null, address));
        rows.add(row("name", plan.currentName(), plan.name()));
        rows.add(row("icon", iconValue(plan.currentIcon()), iconValue(plan.icon())));
        CardValue readers = readers(plan);
        rows.add(row("visibility", !plan.replaces() ? null : !plan.setsVisibility() ? readers
                : CardValue.code("visibility", plan.currentVisibility()), readers));
        if (!plan.dataEndpoints().isEmpty() || !plan.currentDataEndpoints().isEmpty()) {
            rows.add(row("app.dataEndpoints", plan.replaces() ? endpointList(plan.currentDataEndpoints()) : null,
                    endpointList(plan.dataEndpoints())));
        }
        says.add("PERSONAL".equals(plan.visibility()) ? Words.say("card.app.personalNote")
                : Words.say("card.app.readingOnly"));
        data.steps().forEach(s -> rows.add(AreaSupport.changeNamed(s.id(), s.label(), s.now(), s.to())));
        if (data.effect() != null) {
            says.add(data.effect());
        }
        says.add(plan.tools().isEmpty() ? Words.say("card.app.callsNoTools") : Words.say("card.app.changesStillAsk"));
        return new ConfirmCard(says, rows, data.warning(), List.of()).withSections(ImportAppTool.toolSections(plan.tools()));
    }

    private static ConfirmCard.Change row(String field, Object from, Object to) {
        ConfirmCard.Change row = AreaSupport.change(field, from, to);
        return row.from().equals(row.to()) ? row.unchanged() : row;
    }

    private static CardValue iconValue(String icon) {
        return icon == null ? null : CardValue.code("icon", icon);
    }

    // 빈 목록은 "없음"이 아니라 가리지 않음이다 — 목록을 지우는 저장이 좁히는 것으로 읽히지 않게 한다.
    private static CardValue endpointList(List<String> ids) {
        return ids.isEmpty() ? CardValue.word("app.dataEndpointsNotListed") : CardValue.of(ids);
    }

    private static CardValue readers(AppSaves.Plan plan) {
        if (plan.setsVisibility() && "USERS".equals(plan.visibility())) {
            return CardValue.word("app.readByPeople", "names", String.join(", ", plan.sharedWith()));
        }
        return plan.setsVisibility() && "GROUPS".equals(plan.visibility())
                ? CardValue.word("app.readByGroups", "names", String.join(", ", plan.sharedWithGroupNames()))
                : CardValue.code("visibility", plan.visibility());
    }

    private static String code(AppSaves.Rejected e) {
        return switch (e.kind()) {
            case INVALID -> ToolResponse.INVALID_ARGUMENT;
            case FORBIDDEN -> ToolResponse.NOT_AUTHORIZED;
            case CONFLICT -> ToolResponse.PRECONDITION_NOT_MET;
        };
    }

    private static String text(Map<String, Object> arguments, String key) {
        Object value = arguments == null ? null : arguments.get(key);
        return value instanceof String s && !s.isBlank() ? s.strip() : null;
    }

    private static List<String> strings(Object value) {
        if (!(value instanceof List<?> list)) {
            return null;
        }
        return list.stream().filter(String.class::isInstance).map(String.class::cast).toList();
    }

    // 모양이 맞지 않는 것을 버리면 앱의 목록이 말한 것과 다르게 저장된다 — 거절한다.
    private static List<String> dataEndpoints(Object value) {
        if (value == null) {
            return null;
        }
        if (!(value instanceof List<?> list) || !list.stream().allMatch(String.class::isInstance)) {
            throw new IllegalArgumentException("dataEndpoints must be a list of endpointIds");
        }
        return strings(value);
    }

    private static Map<String, List<String>> tools(Object value) {
        if (value == null) {
            return null;
        }
        // 모양이 맞지 않으면 빈 선언으로 읽지 않고 거절한다 — 선언이 비면 앱이 아무것도 못 부르는 것으로 저장돼 버린다.
        try {
            return JsonMappers.DEFAULT.convertValue(value, new TypeReference<Map<String, List<String>>>() {});
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("tools must be an object of server name to a list of tool names");
        }
    }
}
