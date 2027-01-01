package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.ReadVersionsArgs;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.controller.IssueController;
import com.daquv.quvi.controller.SemanticLayerController;
import com.daquv.quvi.controller.SlVersionController;
import com.daquv.quvi.dto.common.BaseResponse;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.ExportScope;
import org.springframework.http.ResponseEntity;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * ReadVersions — 대화한 사람의 Universe 의 Semantic Layer Version(main·이력·Branch·Pull Request·diff)을 화면과 같은
 * 컨트롤러로 읽는다. 범위·역할 판정이 컨트롤러와 서비스에 있고 이 스레드에는 시킨 사람의 신원이 실려 있다. HTTP 층에만 있는
 * 판정(GET {@code /semantic-layer/**} 의 역할)은 여기서 다시 잰다.
 */
public class ReadVersionsHandler extends AbstractToolHandler<ToolState, ReadVersionsArgs> {

    private static final String EXPORT = "export";
    private static final List<String> VIEWS = List.of("main", "activeBranch", "history", "branches", "pullRequests",
            "myPullRequests", "reviewStatus", "conflicts", "diffMain", "diff", "branchIssues", "issueLinkChoices", EXPORT);
    private static final Set<String> PAGING = Set.of("offset", "windowChars");
    private static final Set<String> VERSION = Set.of("versionId", "offset", "windowChars");
    private static final Map<String, Set<String>> TAKES = Map.ofEntries(
            Map.entry("main", PAGING),
            Map.entry("activeBranch", PAGING),
            Map.entry("history", PAGING),
            Map.entry("branches", Set.of("status", "offset", "windowChars")),
            Map.entry("pullRequests", PAGING),
            Map.entry("myPullRequests", PAGING),
            Map.entry("reviewStatus", VERSION),
            Map.entry("conflicts", VERSION),
            Map.entry("diffMain", VERSION),
            Map.entry("diff", Set.of("fromVersionId", "toVersionId", "offset", "windowChars")),
            Map.entry("branchIssues", VERSION),
            Map.entry("issueLinkChoices", VERSION),
            Map.entry(EXPORT, Set.of("versionId", "scope", "offset", "windowChars")));
    // 화면이 고르는 두 양식 — ALL 은 양식을 가르기 전의 호출이 쓰던 값이라 받지 않는다.
    private static final List<String> SCOPES = List.of(ExportScope.SL.name(), ExportScope.GLOBAL.name());
    private static final List<String> STATUSES = List.of(LayerVersionStatus.ACTIVE.name(),
            LayerVersionStatus.PR_OPEN.name(), LayerVersionStatus.MERGED.name(), LayerVersionStatus.CLOSED.name());
    // 내보내기 파일은 한 창에 담기지 않는 크기가 흔해, 화면이 창을 키워 읽는다 — 모델은 고르지 않는다.
    private static final int WINDOW_MIN = 1_000;
    private static final int WINDOW_MAX = 200_000;

    private final SlVersionController versions;
    private final SettingService settingService;
    private final IssueController issues;
    private final SemanticLayerController semanticLayer;

    /** versions 가 null 이면 NOT_CONFIGURED 로 답한다. */
    public ReadVersionsHandler(SlVersionController versions, SettingService settingService) {
        this(versions, settingService, null, null);
    }

    /** @param issues null 이면 branchIssues·issueLinkChoices, semanticLayer 가 null 이면 export 를 NOT_CONFIGURED 로 답한다 */
    public ReadVersionsHandler(SlVersionController versions, SettingService settingService, IssueController issues,
                               SemanticLayerController semanticLayer) {
        super(ReadVersionsArgs.class);
        this.versions = versions;
        this.settingService = settingService;
        this.issues = issues;
        this.semanticLayer = semanticLayer;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.READ_VERSIONS.matches(toolName);
    }

    @Override
    public boolean concurrentSafe(String toolName) {
        return true;
    }

    @Override
    protected String handle(ToolState state, String toolName, ReadVersionsArgs args) {
        if (versions == null) {
            return ToolResponse.error(ToolResponse.NOT_CONFIGURED, "Semantic Layer Versions cannot be read here");
        }
        ReadVersionsArgs a = args == null ? new ReadVersionsArgs(null, null, null, null, null, null, null, null) : args;
        if (a.view() == null || a.view().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "view is required: one of " + VIEWS);
        }
        try {
            String view = ReadToolResponse.oneOf("view", a.view(), VIEWS);
            ReadToolResponse.rejectUntaken(view, given(a), TAKES.get(view));
            Long universeId = UniverseScope.universeIdOf(state, settingService);
            Supplier<ResponseEntity<? extends BaseResponse<?>>> call = switch (view) {
                case "main" -> () -> versions.getMainVersion(universeId);
                // 이 호출이 선 Version 은 컨트롤러가 모른다 — 도구들이 읽고 쓰는 state 의 것을 아래에서 답한다.
                case "activeBranch" -> null;
                case "history" -> () -> versions.getMainHistory(universeId);
                case "branches" -> {
                    String status = ReadToolResponse.oneOf("status", a.status(), STATUSES);
                    yield () -> versions.listBranches(universeId, status);
                }
                case "pullRequests" -> () -> versions.listPullRequests(universeId);
                case "myPullRequests" -> () -> versions.listMyPullRequests(universeId);
                case "reviewStatus" -> {
                    Long id = ReadToolResponse.require(view, "versionId", a.versionId());
                    yield () -> versions.reviewStatus(id);
                }
                case "conflicts" -> {
                    Long id = ReadToolResponse.require(view, "versionId", a.versionId());
                    yield () -> versions.checkConflicts(id);
                }
                case "diffMain" -> {
                    Long id = ReadToolResponse.require(view, "versionId", a.versionId());
                    yield () -> versions.diffBranchVsMain(id);
                }
                case "branchIssues", "issueLinkChoices" -> {
                    Long id = ReadToolResponse.require(view, "versionId", a.versionId());
                    if (issues == null) {
                        throw new ReadToolResponse.Rejected(ToolResponse.NOT_CONFIGURED,
                                "Issues linked to a Branch cannot be read here");
                    }
                    yield "branchIssues".equals(view) ? () -> issues.linked(id) : () -> issues.linkChoices(id);
                }
                case EXPORT -> {
                    Long id = ReadToolResponse.require(view, "versionId", a.versionId());
                    String scope = ReadToolResponse.oneOf("scope", ReadToolResponse.require(view, "scope", a.scope()),
                            SCOPES);
                    if (semanticLayer == null) {
                        throw new ReadToolResponse.Rejected(ToolResponse.NOT_CONFIGURED,
                                "A Version's export file cannot be read here");
                    }
                    yield () -> semanticLayer.exportVersion(id, ExportScope.valueOf(scope));
                }
                default -> {
                    Long from = ReadToolResponse.require(view, "fromVersionId", a.fromVersionId());
                    Long to = ReadToolResponse.require(view, "toVersionId", a.toVersionId());
                    yield () -> versions.diffVersions(from, to);
                }
            };
            return ReadToolResponse.read(view, a.offset(), window(a.windowChars()), () -> {
                AuthContext.requireCurationReader();
                if (call == null) {
                    return Collections.singletonMap("versionId", state.getVersionId());
                }
                ResponseEntity<? extends BaseResponse<?>> response = call.get();
                return response.getBody() == null ? null : response.getBody().getData();
            });
        } catch (ReadToolResponse.Rejected e) {
            return e.response;
        }
    }

    private static int window(Integer requested) {
        if (requested == null) {
            return ReadToolResponse.WINDOW;
        }
        if (requested < WINDOW_MIN || requested > WINDOW_MAX) {
            throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT,
                    "windowChars is " + WINDOW_MIN + " to " + WINDOW_MAX + "; got " + requested);
        }
        return requested;
    }

    private static Map<String, Object> given(ReadVersionsArgs a) {
        Map<String, Object> m = new HashMap<>();
        m.put("versionId", a.versionId());
        m.put("status", a.status());
        m.put("fromVersionId", a.fromVersionId());
        m.put("toVersionId", a.toVersionId());
        m.put("offset", a.offset());
        m.put("scope", a.scope());
        m.put("windowChars", a.windowChars());
        return m;
    }
}
