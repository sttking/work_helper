package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.ReadUniversesArgs;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.DbSourceController;
import com.daquv.quvi.controller.UniverseController;
import com.daquv.quvi.dto.common.BaseResponse;
import com.daquv.quvi.dto.dbsource.DbSourceResponseDto;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.Entry;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.EntryView;
import com.daquv.quvi.service.checkpoint.VersionChain;
import com.daquv.quvi.service.checkpoint.VersionItemKind;
import org.springframework.http.ResponseEntity;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * ReadUniverses — Universe 화면이 보이는 것(보이는 Universe, 그 DB Source, Assignment Condition 과 그 Resources Version)과 조립에
 * 고를 DB Source 를 화면과 같은 컨트롤러로 읽는다. 무엇이 보이는지는 컨트롤러가 이 스레드에 실린 신원으로 좁힌다. HTTP 층에만 있는
 * 판정(DB Source 목록과 Resources Version 의 역할)은 여기서 다시 잰다.
 */
public class ReadUniversesHandler extends AbstractToolHandler<ToolState, ReadUniversesArgs> {

    static final String ASSIGNMENT_HISTORY = "assignmentHistory";
    private static final List<String> VIEWS = List.of("universes", "sources", "assignmentConditions",
            ASSIGNMENT_HISTORY, "dbSources");
    private static final Map<String, Set<String>> TAKES = Map.of(
            "universes", Set.of("offset"),
            "sources", Set.of("universeId", "offset"),
            "assignmentConditions", Set.of("offset"),
            ASSIGNMENT_HISTORY, Set.of("universeId", "offset"),
            "dbSources", Set.of("offset"));
    // Assignment Condition 의 기록은 사슬에 쌓이기만 한다 — 최근 것부터 이만큼. 더 앞의 것은 Resources Version 화면이 거른다.
    static final int RECENT = 200;

    private final UniverseController universes;
    private final DbSourceController dbSources;
    private final CheckpointVersionService versions;

    public ReadUniversesHandler(UniverseController universes, DbSourceController dbSources) {
        this(universes, dbSources, null);
    }

    /** @param versions Resources Version — 없는 자리(그 bean 이 없는 시험 context)면 null 이고 view assignmentHistory 가 거절된다 */
    public ReadUniversesHandler(UniverseController universes, DbSourceController dbSources,
                                CheckpointVersionService versions) {
        super(ReadUniversesArgs.class);
        this.universes = universes;
        this.dbSources = dbSources;
        this.versions = versions;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.READ_UNIVERSES.matches(toolName);
    }

    @Override
    public boolean concurrentSafe(String toolName) {
        return true;
    }

    @Override
    protected String handle(ToolState state, String toolName, ReadUniversesArgs args) {
        ReadUniversesArgs a = args == null ? new ReadUniversesArgs(null, null, null) : args;
        if (a.view() == null || a.view().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "view is required: one of " + VIEWS);
        }
        try {
            String view = ReadToolResponse.oneOf("view", a.view(), VIEWS);
            Map<String, Object> given = new LinkedHashMap<>();
            given.put("universeId", a.universeId());
            given.put("offset", a.offset());
            ReadToolResponse.rejectUntaken(view, given, TAKES.get(view));
            return switch (view) {
                case "universes" -> ReadToolResponse.read(view, a.offset(), () -> dataOf(universes.listNames()));
                case "sources" -> {
                    Long id = ReadToolResponse.require(view, "universeId", a.universeId());
                    yield ReadToolResponse.read(view, a.offset(), () -> dataOf(universes.getDbSources(id)));
                }
                case "assignmentConditions" ->
                        ReadToolResponse.read(view, a.offset(), () -> dataOf(universes.assignmentConditions()));
                case ASSIGNMENT_HISTORY ->
                        ReadToolResponse.read(view, a.offset(), () -> assignmentHistory(a.universeId()));
                default -> ReadToolResponse.read(view, a.offset(), () -> {
                    // GET /db-connections 의 매처 — Auditor 는 Universe 는 읽어도 DB Source 목록은 못 읽는다.
                    AuthContext.requireAnyRole(QuviRole.UNIVERSE_ADMIN, QuviRole.SYSTEM_ADMIN, QuviRole.SL_EDITOR);
                    List<DbSourceResponseDto> all = dataOf(dbSources.getConnections(false));
                    return all == null ? List.of() : all.stream().map(ReadUniversesHandler::selectable).toList();
                });
            };
        } catch (ReadToolResponse.Rejected e) {
            return e.response;
        }
    }

    // Resources Version 화면과 같은 사람과 같은 가림 — 읽는 역할은 그 컨트롤러의 매처, 남의 Universe 를 가리는 것은 service 다.
    private Map<String, Object> assignmentHistory(Long universeId) {
        if (versions == null) {
            throw new ReadToolResponse.Rejected(ToolResponse.TOOL_NOT_AVAILABLE, "Resources Version cannot be read "
                    + "in this deployment.");
        }
        if (!AuthContext.hasUniverseAdminAccess()) {
            AuthContext.requireAnyRole(QuviRole.ACCESS_ADMIN, QuviRole.AUDITOR);
        }
        CheckpointVersionService.Page page = versions.list(VersionChain.RESOURCES, new CheckpointVersionService.Filter(
                null, null, null, null, null, Set.of(VersionItemKind.UNIVERSE_ASSIGNMENT)), 0, RECENT);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", page.total());
        out.put("entries", page.items().stream()
                .filter(v -> universeId == null || universeId.equals(v.entry().universeId()))
                .map(ReadUniversesHandler::assignmentEntry).toList());
        return out;
    }

    private static Map<String, Object> assignmentEntry(EntryView v) {
        Entry e = v.entry();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("entryId", e.id());
        m.put("number", v.number());
        m.put("at", e.at());
        m.put("actor", e.actor());
        m.put("universeId", e.universeId());
        m.put("item", e.label());
        m.put("op", e.op());
        m.put("before", e.before() == null ? null : e.before().get("condition"));
        m.put("after", e.after() == null ? null : e.after().get("condition"));
        if (e.restoredFrom() != null) m.put("restoredFrom", e.restoredFrom());
        m.put("restorable", v.restorable());
        if (!v.restorable()) m.put("whyNotRestorable", ResourcesVersionViews.whyNot(v.notRestorable()));
        return m;
    }

    // 접속 좌표와 계정은 싣지 않는다 — 조립에 고르는 데는 id 와 이름이면 된다.
    private static Map<String, Object> selectable(DbSourceResponseDto s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("dbSourceId", s.getId());
        m.put("label", s.getLabel());
        m.put("dbType", s.getDbType());
        m.put("connectionType", s.getConnectionType());
        return m;
    }

    private static <T> T dataOf(ResponseEntity<? extends BaseResponse<T>> response) {
        return response.getBody() == null ? null : response.getBody().getData();
    }
}
