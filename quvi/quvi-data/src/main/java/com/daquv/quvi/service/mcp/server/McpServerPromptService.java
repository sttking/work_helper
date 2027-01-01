package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.common.tool.ToolAccess;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.branchcontext.BranchContextService;
import com.daquv.quvi.dto.sl.BranchListResponse;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * MCP 정방향 서버 prompt 서비스 — {@code prompts/list} + {@code prompts/get}.
 *
 *
 * <p><b>왜 tool 이 아니라 prompt 인가.</b> branch 는 <b>사람이 다루는 축</b>이다 — TUI 에서도 콘솔 대화 화면의
 * agent 는 branch 를 모르고 사람이 화면에서 고른다. MCP 로 오면서 이걸 tool 로
 * 주면 밖의 agent 에게 사람 일을 시키는 것이 된다. MCP prompts 는 <b>사람이 호출하는</b> primitive 이고
 * client 는 이를 슬래시 커맨드로 노출하므로(Claude Code: {@code /mcp__<server>__<prompt>}), TUI 의
 * 슬래시 커맨드가 채널을 건너 그대로 재현된다. 그래서 agent 의 tool 카탈로그에는 branch tool 을 얹지 않고
 * (컨텍스트 오염 0), branch 는 사람이 필요할 때만 개입한다.
 *
 * <p><b>{@code /resume} 은 왜 없나.</b> TUI 의 {@code /resume} 은 <i>대화</i>와 <i>branch</i> 두 상태를
 * 함께 복원한다. MCP 는 대화를 소유하지 않으므로(대화는 client 것이고 quvi-data 는 저장조차 하지 않는다)
 * 복원할 것이 branch 뿐이라 {@code branch} 와 같아진다. 대화 재개는 client 의 몫이다.
 *
 * <p><b>평소엔 이것도 필요 없다.</b> 재접속의 branch 연속성은 MCP 채널 포인터
 * ({@code BranchContextService#resolveMcpBranch})가 자동으로 처리한다. 이 prompt 는 사람이 "다른 branch 로
 * 옮기겠다"·"새로 시작하겠다" 고 <b>명시할 때</b>의 창구다.
 */
@Slf4j
@Service
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
@RequiredArgsConstructor
public class McpServerPromptService {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final String MAIN = LayerVersion.MAIN_BRANCH_NAME;

    /** 유일한 prompt 이름 — client 에 {@code /mcp__quvi-bot__branch} 로 노출된다. */
    static final String PROMPT_BRANCH = "branch";
    /** {@code target} 인자의 "새 branch" 예약어. */
    private static final String TARGET_NEW = "new";
    private static final String ARG_TARGET = "target";

    private final BranchContextService branchContextService;
    private final SlVersionService slVersionService;
    // MCP prompt 는 공통 입구를 타지 않는다 — 화면에서 하면 남는 Branch 작업을 여기서 직접 남긴다.
    private final AuditLogService auditLogService;
    private final SettingService settingService;

    /** prompts/list — 사람이 칠 슬래시 커맨드 카탈로그. Branch 를 읽지 않는 사람(Access Admin 만 가진 사람)에게는 비었다. */
    public JsonNode listPrompts() {
        if (!ToolAccess.readsCuration(AuthContext.getCurrentRoles())) {
            return emptyPromptList();
        }
        ObjectNode prompt = MAPPER.createObjectNode();
        prompt.put("name", PROMPT_BRANCH);
        prompt.put("description",
                "Show or change the Semantic Layer Branch this MCP connection writes to. "
                        + "No argument shows the current branch and the available ones; "
                        + "'new' starts a fresh branch; any other value switches to that branch name.");

        ArrayNode args = MAPPER.createArrayNode();
        ObjectNode target = MAPPER.createObjectNode();
        target.put("name", ARG_TARGET);
        target.put("description", "Branch name to switch to, 'new' for a fresh branch, "
                + "'main' to read main, or empty to just show the current state.");
        target.put("required", false);
        args.add(target);
        prompt.set("arguments", args);

        ArrayNode prompts = MAPPER.createArrayNode();
        prompts.add(prompt);
        ObjectNode result = MAPPER.createObjectNode();
        result.set("prompts", prompts);
        return result;
    }

    /** branch 가 없는 표면({@link McpSurface#isBranchScoped()} false)의 prompts/list — 다룰 대상이 없다. */
    public JsonNode emptyPromptList() {
        ObjectNode result = MAPPER.createObjectNode();
        result.set("prompts", MAPPER.createArrayNode());
        return result;
    }

    /**
     * prompts/get — 사람이 슬래시 커맨드를 친 결과. 인자에 따라 조회/전환/신규를 수행하고, 결과 문장을
     * 대화에 주입한다(client 가 message 를 그대로 대화에 넣으므로 agent 도 뒤이어 맥락을 안다).
     *
     * <p>전환은 상태 변경이지만 <b>사람이 명시 호출한 시점</b>에만 일어나므로 prompt 에서 수행하는 것이
     * 제자리다 — agent 가 임의로 부를 수 없는 것이 요점이다.
     *
     * @return prompts/get result, 또는 알 수 없는 prompt 이름이면 {@code null}
     */
    public JsonNode getPrompt(McpSession session, String name, Map<String, Object> arguments) {
        if (!PROMPT_BRANCH.equals(name)) {
            return null;
        }
        session.getLock().lock();
        try {
            Object raw = arguments == null ? null : arguments.get(ARG_TARGET);
            String target = raw == null ? null : String.valueOf(raw).trim();
            return promptResult(branchAction(session, target));
        } catch (Exception e) {
            return promptResult("Branch command failed: "
                    + failureText(e, "MCP prompts/get 실패 (prompt=" + name + ", userId=" + session.getUserId() + ")"));
        } finally {
            session.getLock().unlock();
        }
    }

    // ── branch 동작 ─────────────────────────────────────────────────────────

    private String branchAction(McpSession session, String target) {
        // 이 표면의 문턱(mayConverse)은 Access Admin 도 들인다 — Branch 는 큐레이션 몫이라 그 사람에게는 이름도 보이지 않는다.
        if (!ToolAccess.readsCuration(AuthContext.getCurrentRoles())) {
            recordRefused(session, session.getUniverseId(), target, "Semantic Layer 를 읽는 역할 아님");
            return "Semantic Layer Branches are for the people who work with the Semantic Layer, and this account's "
                    + "roles do not open them. Nothing was changed.";
        }
        // 목록·fork·전환 모두 session 의 Universe 에서 일어난다 — tools/call 과 같은 문턱을 지나야 떠난 Universe 에 Branch 를 열지 않는다.
        String universeChange = McpToolSupport.universeChange(session, settingService);
        if (universeChange != null) {
            log.info("MCP forward: /branch 거절 — {} (userId={})", universeChange, session.getUserId());
            recordRefused(session, session.getUniverseId(), target, universeChange);
            return McpToolSupport.UNIVERSE_CHANGED_TEXT;
        }
        Long universeId = session.getUniverseId();
        if (universeId == null) {
            recordRefused(session, null, target, "Universe 미설정");
            return "No universe is configured for this MCP connection, so there is no semantic-layer "
                    + "branch to show or switch. Configure an active universe first.";
        }
        if (target == null || target.isEmpty()) {
            return status(session, universeId);
        }
        if (TARGET_NEW.equalsIgnoreCase(target)) {
            return startNew(session, universeId);
        }
        if (MAIN.equalsIgnoreCase(target)) {
            return pinMain(session, universeId);
        }
        return switchTo(session, universeId, target);
    }

    /** 인자 없음 — 현재 branch + 선택 가능한 목록. */
    private String status(McpSession session, Long universeId) {
        StringBuilder sb = new StringBuilder();
        McpGonePin.Gone gone = McpGonePin.repinMain(session, slVersionService, branchContextService);
        if (gone != null) {
            sb.append(gone.notice(McpServer.branchCommand())).append("\n\n");
        }
        sb.append("This MCP connection is currently writing to: ").append(describePinned(session)).append('\n');
        BranchListResponse list = appendBranchList(sb, universeId);
        if (!session.isPinnedMain() && isBehindMain(list, session.getPinnedVersionId())) {
            // branch 는 fork 때의 main 을 복사해 산다 — 그 뒤 main 에 merge 된 도구 배선은 rebase 전까지 tools/list 에
            // 없다. rebase 는 충돌을 사람이 골라야 할 수 있어 여기서 하지 않고 화면으로 보낸다.
            sb.append("\nThis branch is behind main — tools and changes merged into main after it was created are"
                    + " not in it. Rebase it from the Semantic Layer screen's branch list (or the branch bar in the"
                    + " console conversation screen), then reconnect this MCP server so its tool list is read again.\n");
        }
        sb.append("\nTo change it, run this command again with a branch name, "
                + "with 'new' to start a fresh branch, or with 'main' to read main without editing.");
        return sb.toString();
    }

    /** {@code new} — main 에서 새 branch 를 fork 하고 채널 포인터까지 옮긴다. */
    private String startNew(McpSession session, Long universeId) {
        // Branch 를 읽는 사람에는 Auditor 도 있다 — Branch 를 여는 줄은 agent 의 CreateBranch 와 같은 줄로 따로 잰다.
        if (ToolAccess.of(ToolName.CREATE_BRANCH.wire(), AuthContext.getCurrentRoles())
                != ToolAccess.Access.LOAD) {
            log.info("MCP forward: /branch new 거절 — Semantic Layer Editor 아님 (userId={})", session.getUserId());
            recordRefused(session, universeId, TARGET_NEW, "Semantic Layer Editor 아님");
            return "Starting a new Semantic Layer Branch needs the Semantic Layer Editor role, which this account"
                    + " does not have. The current branch is unchanged; run this command with a branch name or"
                    + " 'main' to switch, or with no argument to see the current state.";
        }
        BranchContextService.EnsureResult forked;
        try {
            forked = branchContextService.forkBranchForUser(session.getUserId(), universeId);
        } catch (RuntimeException e) {
            // 던진 것은 getPrompt 가 client 문장으로 바꾼다 — 줄은 여기서만 남길 수 있다.
            recordRefused(session, universeId, TARGET_NEW, e.getMessage());
            throw e;
        }
        repin(session, universeId, forked.versionId(), forked.branchName(), false);
        auditLogService.recordAs(session.getUserId(), AuditLogService.ACTION_BRANCH_CREATE,
                branchTarget(forked.branchName()), true, null,
                requestSummary(TARGET_NEW, universeId, forked.versionId()));
        log.info("MCP forward: /branch new — fork (userId={}, branch={})",
                session.getUserId(), forked.branchName());
        return "Started a new Semantic Layer Branch '" + forked.branchName() + "'. "
                + "Edits through this MCP connection from now on land there, including after a reconnect. "
                + "Re-read with GetTableSchema/GetContext before editing — its content can differ from the previous"
                + " branch.";
    }

    /** {@code main} — main 을 읽되 포인터는 해제해, 다음 write 가 새로 fork 하게 한다. */
    private String pinMain(McpSession session, Long universeId) {
        LayerVersion main = slVersionService.findMainVersionForUniverse(universeId).orElse(null);
        if (main == null) {
            recordRefused(session, universeId, MAIN, "main 없음");
            return "This universe has no main version.";
        }
        session.pinBranch(main.getVersionId(), MAIN, true);
        branchContextService.forgetMcpBranch(session.getUserId(), universeId);
        auditLogService.recordAs(session.getUserId(), AuditLogService.ACTION_BRANCH_SWITCH,
                branchTarget(MAIN), true, null, requestSummary(MAIN, universeId, main.getVersionId()));
        return "Now reading main. main is never written directly — the next edit will automatically start a "
                + "new branch. Re-read with GetTableSchema/GetContext before editing — main can differ from the"
                + " previous branch.";
    }

    /** 이름으로 전환 — ACTIVE branch 만. 없으면 목록을, 대소문자만 다른 여럿이 맞으면 그 이름들을 되돌려준다. */
    private String switchTo(McpSession session, Long universeId, String name) {
        List<LayerVersion> matches = findActiveBranchesByName(universeId, name);
        if (matches.isEmpty()) {
            recordRefused(session, universeId, name, "ACTIVE Branch 없음");
            StringBuilder sb = new StringBuilder();
            sb.append("No active branch named '").append(name).append("' in this universe.\n");
            appendBranchList(sb, universeId);
            return sb.toString();
        }
        if (matches.size() > 1) {
            recordRefused(session, universeId, name, "대소문자만 다른 ACTIVE Branch 가 여럿");
            return "More than one active branch in this universe is named '" + name + "' when case is ignored: "
                    + matches.stream().map(v -> "'" + v.getBranchName() + "'").collect(Collectors.joining(", "))
                    + ". The current branch is unchanged; run this command again with one exactly as it is written.";
        }
        LayerVersion found = matches.get(0);
        repin(session, universeId, found.getVersionId(), found.getBranchName(), false);
        auditLogService.recordAs(session.getUserId(), AuditLogService.ACTION_BRANCH_SWITCH,
                branchTarget(found.getBranchName()), true, null,
                requestSummary(name, universeId, found.getVersionId()));
        log.info("MCP forward: /branch switch (userId={}, branch={})",
                session.getUserId(), found.getBranchName());
        return "Switched to branch '" + found.getBranchName() + "'. Edits through this MCP connection now land there, "
                + "including after a reconnect. Re-read with GetTableSchema/GetContext before editing — its content"
                + " can differ from the previous branch.";
    }

    // 공통 입구(AuditTargetNamer)·agent 의 CreateBranch·자동 닫기 줄(SlBranchIdleService)과 같은 모양이다 —
    // 같은 Branch 를 모든 줄이 같은 글자로 가리켜야 대상 조각 거르기가 한쪽 줄을 놓치지 않는다. 좌표는 요청 요약에 둔다.
    private static String branchTarget(String branchName) {
        return "Branch " + branchName;
    }

    // 막힌 줄 — 허용된 줄과 같은 Action·요청 요약이고, Target 은 사람이 가리킨 이름이다. new 는 아직 이름이 없어 비운다.
    // 조회(인자 없음)는 허용돼도 줄이 없으니 막혀도 남기지 않는다.
    private void recordRefused(McpSession session, Long universeId, String target, String reason) {
        if (target == null || target.isEmpty()) {
            return;
        }
        boolean isNew = TARGET_NEW.equalsIgnoreCase(target);
        String branch = isNew ? null : branchTarget(MAIN.equalsIgnoreCase(target) ? MAIN : target);
        auditLogService.recordAs(session.getUserId(),
                isNew ? AuditLogService.ACTION_BRANCH_CREATE : AuditLogService.ACTION_BRANCH_SWITCH,
                branch, false, reason, requestSummary(target, universeId, null));
    }

    private static String requestSummary(String target, Long universeId, Long versionId) {
        String command = TARGET_NEW.equalsIgnoreCase(target) ? "MCP /branch new"
                : MAIN.equalsIgnoreCase(target) ? "MCP /branch main" : "MCP /branch";
        return command + " universeId=" + universeId + (versionId == null ? "" : " versionId=" + versionId);
    }

    /** session pin + 채널 포인터를 함께 옮긴다. */
    private void repin(McpSession session, Long universeId, Long versionId, String branchName, boolean isMain) {
        session.pinBranch(versionId, branchName, isMain);
        branchContextService.rememberMcpBranch(session.getUserId(), universeId, versionId);
    }

    // ── helpers ─────────────────────────────────────────────────────────────

    private String describePinned(McpSession session) {
        if (session.getPinnedVersionId() == null) {
            return "(no branch resolved yet — the first edit will start one)";
        }
        return session.isPinnedMain()
                ? "main (read-only; the next edit will start a new branch)"
                : "branch '" + session.getPinnedBranchName() + "'";
    }

    /** @return 읽은 목록 — 못 읽었으면 {@code null} */
    private BranchListResponse appendBranchList(StringBuilder sb, Long universeId) {
        try {
            BranchListResponse list = slVersionService.listBranchesForUniverse(
                    universeId, LayerVersionStatus.ACTIVE.name());
            if (list == null || list.getBranches() == null || list.getBranches().isEmpty()) {
                sb.append("There are no other active branches in this Universe.\n");
                return list;
            }
            sb.append("Active branches:\n");
            for (LayerVersion v : list.getBranches()) {
                sb.append("  - ").append(v.getBranchName());
                if (isBehindMain(list, v.getVersionId())) sb.append(" (behind main)");
                sb.append('\n');
            }
            return list;
        } catch (Exception e) {
            sb.append("(could not list branches: ")
                    .append(failureText(e, "MCP /branch: 목록 조회 실패 (universeId=" + universeId + ")"))
                    .append(")\n");
            return null;
        }
    }

    /**
     * 실패를 MCP client 에 내보낼 문장으로 — 호출자가 고칠 수 있는 거절은 그 문장 그대로, 그 밖은 원문 대신 일반 문장과
     * 오류 ID 다. 원문(DB driver·내부 주소·SQL)은 그 ID 를 단 ERROR 줄에만 남는다.
     */
    private static String failureText(Exception e, String context) {
        if (McpToolSupport.isRefusal(e)) {
            log.info("{}: {}", context, e.getMessage());
            return McpToolSupport.errorText(e);
        }
        String errorId = AgentExceptions.currentReferenceId();
        if (errorId == null) {
            errorId = AgentExceptions.newReferenceId();
        }
        log.error("{} [오류 ID: {}]", context, errorId, e);
        return AgentExceptions.operatorMessage(e, errorId);
    }

    /** 그 branch 를 판 뒤 main 이 더 나아갔는가. 목록에 없거나 main 을 모르면 아니라고 본다 — 모르는 것을 경고하지 않는다. */
    private static boolean isBehindMain(BranchListResponse list, Long versionId) {
        if (list == null || list.getMain() == null || list.getBranches() == null || versionId == null) return false;
        Long mainId = list.getMain().getVersionId();
        return list.getBranches().stream()
                .filter(v -> versionId.equals(v.getVersionId()))
                .anyMatch(v -> v.getSourceVersionId() != null && !v.getSourceVersionId().equals(mainId));
    }

    /** 쓴 그대로의 이름이 있으면 그 하나, 없으면 대소문자만 다른 것 전부. */
    private List<LayerVersion> findActiveBranchesByName(Long universeId, String name) {
        BranchListResponse list = slVersionService.listBranchesForUniverse(universeId, LayerVersionStatus.ACTIVE.name());
        if (list == null || list.getBranches() == null) {
            return List.of();
        }
        // 대소문자만 다른 이름은 이제 만들 수 없지만 그 전에 만든 짝은 함께 살아 있다 — 대소문자를 무시하고 첫 것을 고르면
        // 사람이 가리키지 않은 Branch 에 쓴다.
        return list.getBranches().stream()
                .filter(v -> name.equals(v.getBranchName()))
                .findFirst()
                .map(List::of)
                .orElseGet(() -> list.getBranches().stream()
                        .filter(v -> name.equalsIgnoreCase(v.getBranchName()))
                        .toList());
    }

    /** MCP prompts/get 응답 — 단일 user 메시지로 대화에 주입된다. */
    private JsonNode promptResult(String text) {
        ObjectNode content = MAPPER.createObjectNode();
        content.put("type", "text");
        content.put("text", text);

        ObjectNode message = MAPPER.createObjectNode();
        message.put("role", "user");
        message.set("content", content);

        ArrayNode messages = MAPPER.createArrayNode();
        messages.add(message);

        ObjectNode result = MAPPER.createObjectNode();
        result.put("description", "Semantic Layer Branch");
        result.set("messages", messages);
        return result;
    }
}
