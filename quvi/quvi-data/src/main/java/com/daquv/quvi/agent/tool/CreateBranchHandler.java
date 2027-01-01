package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CreateBranchArgs;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.dto.issue.IssueLinkRequest;
import com.daquv.quvi.entity.IssueKind;
import com.daquv.quvi.entity.IssueLinkType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.issue.IssueService;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * CreateBranch — main 위의 대화를 agent 가 지은 이름의 새 Branch 로 옮긴다. 이미 Branch 위면 아무것도 만들지 않고 그 Branch 를
 * 알린다: 대화를 다른 Branch 로 옮기는 것은 사람이다.
 */
public class CreateBranchHandler extends AbstractToolHandler<ToolState, CreateBranchArgs> {

    static final Pattern NAME = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*");
    static final int NAME_MAX = 60;

    private final LayerVersionRepository versionRepository;
    private final IssueService issueService;
    private final SettingService settingService;

    /** {@code issueService} 가 null 이면 issueId 를 받지 않는다. */
    public CreateBranchHandler(LayerVersionRepository versionRepository, IssueService issueService,
                               SettingService settingService) {
        super(CreateBranchArgs.class);
        this.versionRepository = versionRepository;
        this.issueService = issueService;
        this.settingService = settingService;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.CREATE_BRANCH.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, CreateBranchArgs args) {
        String name = args == null || args.name() == null ? "" : args.name().strip();
        if (name.isEmpty()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "name is required — a short name for what you are about to change, such as fix-revenue-expression");
        }
        if (name.length() > NAME_MAX || !NAME.matcher(name).matches() || LayerVersion.MAIN_BRANCH_NAME.equals(name)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "name `" + name + "` is not allowed: use lowercase"
                    + " letters, digits and single hyphens, at most " + NAME_MAX + " characters, not main");
        }
        String description = args.description() == null || args.description().isBlank()
                ? name : args.description().strip();

        Long opened;
        try {
            opened = state.openBranch(name, description);
        } catch (BusinessException e) {
            if (e.getHttpStatus() == null || e.getHttpStatus().is5xxServerError()) {
                throw e;
            }
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "Branch `" + name + "` was not created: " + e.getMessage());
        }
        Map<String, Object> data = new LinkedHashMap<>();
        if (opened == null) {
            String current = versionRepository.findById(state.getVersionId())
                    .map(LayerVersion::getBranchName).orElse(null);
            data.put("created", false);
            data.put("branch", current);
            data.put("message", "This conversation is already on Branch `" + current + "`, and edits go there."
                    + " Only a person moves a conversation to another Branch.");
            return ToolResponse.success(data);
        }
        // 사람 없는 run 의 opener 는 이름이 겹치면 번호를 붙여 연다 — 모델에게는 실제로 열린 이름을 알린다.
        name = versionRepository.findById(opened).map(LayerVersion::getBranchName).orElse(name);
        data.put("created", true);
        data.put("branch", name);
        if (args.issueId() != null) {
            String linkError = link(state, args.issueId(), opened);
            if (linkError == null) {
                data.put("linkedIssue", args.issueId());
            } else {
                data.put("linkError", linkError);
            }
        }
        data.put("message", "Edits in this conversation now go to Branch `" + name + "`. main is unchanged until a"
                + " person merges it" + (data.containsKey("linkedIssue") ? "; merging closes the linked Issue." : "."));
        return ToolResponse.success(data);
    }

    // Branch 는 이미 열렸다 — 연결이 실패해도 되돌리지 않고 그 까닭을 돌려준다.
    private String link(ToolState state, Long issueId, Long branchVersionId) {
        if (issueService == null) {
            return "Issues are not available here";
        }
        // 연결은 Issue 화면에서 Issue 를 다루는 역할만 한다 — IssueService 는 역할을 재지 않는다(컨트롤러가 잰다).
        if (!AuthContext.hasAnyRole(IssueService.HANDLERS)) {
            return "Issue #" + issueId + " was not linked: this person cannot link Issues";
        }
        IssueService.Actor me = UniverseScope.actor(state, settingService);
        if (me == null) {
            return UniverseScope.reason(state);
        }
        try {
            // merge 는 VOC Issue 를 닫지 않는다 — 그 고침은 VOC 를 연결한 별도의 Work Issue 가 Branch 를 맡는다.
            IssueDto issue = issueService.get(me, issueId);
            if (issue != null && IssueKind.VOC.name().equals(issue.kind())) {
                return "Issue #" + issueId + " was not linked: it is a VOC Issue, and a merge never closes one — an"
                        + " operator closes it on the Issue screen after answering the reporter. Link the Branch to a"
                        + " separate Work Issue that links this VOC (EditIssues op create) instead";
            }
            issueService.link(me, issueId,
                    new IssueLinkRequest(IssueLinkType.BRANCH.name(), String.valueOf(branchVersionId), null));
            return null;
        } catch (BusinessException e) {
            return "Issue #" + issueId + " was not linked: " + e.getMessage();
        }
    }
}
