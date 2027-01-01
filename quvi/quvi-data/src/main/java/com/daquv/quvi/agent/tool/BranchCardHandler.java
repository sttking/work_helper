package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.BranchCardArgs;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.SlVersionController;
import com.daquv.quvi.dto.common.BaseResponse;
import com.daquv.quvi.dto.sl.ConflictCheckResult;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.PartialMergeRequest;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.dto.sl.EvalCaseMergeCascadeDto;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SlReviewVerdict;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.LayerVersionTextLimits;
import com.daquv.quvi.service.sl.branch.SlReviewService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import static com.daquv.quvi.entity.LayerVersion.MAIN_BRANCH_NAME;

/**
 * EditVersions — 사람이 할 Version 수명의 일(op: 옮겨 서기, Pull Request 열기·거두기·판정·닫기, Pull Request 나 Branch 의 merge,
 * Branch 닫기·다시 열기·고치기·되돌리기·rebase, main 되돌리기, version 지우기, 첫 main 만들기)을 카드로 세운다. 아무것도 쓰지 않는다: [Apply] 를 누른 사람이 그 사람으로
 * 버전 화면과 같은 경로를 부른다. 이 사람이 지금 할 수 없는 일은 카드도 세우지 않는다 — 누를 때 서버가 다시 잰다.
 */
public class BranchCardHandler extends AbstractToolHandler<ToolState, BranchCardArgs> {

    static final int MAX_ENTRIES = 500;
    static final int MAX_RESOLUTIONS = 500;
    static final int MAX_TEXT = 2_000;

    private static final String FROM_READ = " — take one from ReadVersions view branches";
    private static final List<LayerVersionStatus> LIVE = List.of(LayerVersionStatus.ACTIVE, LayerVersionStatus.PR_OPEN);

    // act 는 web_quvi 카드와 MCP 의 사람 결정이 갈래를 고르는 값이고 지난 대화 기록에도 남아 있다 — op 이름을 따라 바꾸지 않는다.
    // merge 는 대상이 갈래를 고른다: 열린 Pull Request 면 kind pull-request, 열린 Branch 면 kind branch 카드다.
    enum Op {
        SWITCH_BRANCH("switchBranch", "switch"),
        OPEN_PULL_REQUEST("openPullRequest", "open-pr"),
        WITHDRAW_PULL_REQUEST("withdrawPullRequest", "withdraw-pr"),
        CLOSE_BRANCH("closeBranch", "close"),
        REOPEN_BRANCH("reopenBranch", "reopen"),
        MERGE("merge", "merge"),
        EDIT_BRANCH("editBranch", "edit"),
        DISCARD_CHANGES("discardChanges", "discard"),
        REBASE_BRANCH("rebaseBranch", "rebase"),
        REVERT_MAIN("revertMain", "revert"),
        DELETE_VERSION("deleteVersion", "delete"),
        CREATE_MAIN("createMain", "create-version"),
        REVIEW_PULL_REQUEST("reviewPullRequest", "review"),
        DECLINE_PULL_REQUEST("declinePullRequest", "decline");

        final String wire;
        final String act;

        Op(String wire, String act) {
            this.wire = wire;
            this.act = act;
        }

        static Op of(String value) {
            return Arrays.stream(values()).filter(op -> op.wire.equalsIgnoreCase(value.strip())).findFirst()
                    .orElse(null);
        }

        static List<String> wires() {
            return Arrays.stream(values()).map(op -> op.wire).toList();
        }
    }

    private final SlVersionController versions;
    private final SlReviewService reviews;
    private final LayerVersionRepository versionRepository;
    private final SemanticTableRepository tables;
    private final SettingService settingService;
    private final VersionTests tests;

    /** versions 가 null 이면 NOT_CONFIGURED 로 답한다. */
    public BranchCardHandler(SlVersionController versions, SlReviewService reviews,
                             LayerVersionRepository versionRepository, SemanticTableRepository tables,
                             SettingService settingService) {
        super(BranchCardArgs.class);
        this.versions = versions;
        this.reviews = reviews;
        this.versionRepository = versionRepository;
        this.tables = tables;
        this.settingService = settingService;
        this.tests = new VersionTests(versions);
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.EDIT_VERSIONS.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, BranchCardArgs given) {
        if (versions == null || reviews == null || versionRepository == null || tables == null
                || settingService == null) {
            return ToolResponse.error(ToolResponse.NOT_CONFIGURED, "Semantic Layer Versions cannot be reached here");
        }
        BranchCardArgs args = given == null
                ? new BranchCardArgs(null, null, null, null, null, null, null, null, null, null, null, null) : given;
        // 미리보기는 아무것도 쓰지 않아 카드도 누를 사람도 없다 — 사람 없는 turn 에서도 곧바로 돈다.
        if (args.op() != null && VersionTests.OP.equals(args.op().strip())) {
            return tests.run(state, args);
        }
        // 하는 사람은 카드를 누르는 사람이라, 누를 사람이 없는 turn 에서는 카드도 세우지 않는다.
        if (!state.hasScreenForCards()) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE,
                    "This is done by a person confirming a card in the console conversation screen, or on the version screen, "
                            + "and no person is present in this turn. Nothing was changed; say in your result what a person should do.");
        }
        if (args.op() == null || args.op().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "op is required: one of " + Op.wires());
        }
        Op op = Op.of(args.op());
        if (op == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "op `" + args.op() + "` is not one of " + Op.wires());
        }
        if (op != Op.CREATE_MAIN && args.versionId() == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "versionId is required" + source(op));
        }

        Map<String, Object> card = new LinkedHashMap<>();
        String missing = readArguments(op, args, card);
        if (missing != null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, missing);
        }
        String refusal;
        try {
            AuthContext.requireCurationReader();
            refusal = op == Op.CREATE_MAIN ? createMain(state, card) : onVersion(state, op, args, card);
        } catch (BusinessException e) {
            HttpStatus http = e.getHttpStatus();
            if (http != HttpStatus.FORBIDDEN && http != HttpStatus.UNAUTHORIZED) {
                throw e;
            }
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, e.getMessage());
        } catch (Refused r) {
            return ToolResponse.error(r.code, r.getMessage());
        }
        if (refusal != null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, refusal);
        }
        card.values().removeIf(Objects::isNull);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("applied", false);
        data.put("suggestion", card);
        data.put("message", "Nothing is changed yet — the operator checks the card under this call and presses Apply. "
                + "Wait for them to say so.");
        return ToolResponse.success(data);
    }

    // 서버에 묻기 전에 인자만으로 정해지는 것 — 카드에 설 값을 채우고, 빠진 필수 값이면 그 문장을 돌려준다.
    private static String readArguments(Op op, BranchCardArgs args, Map<String, Object> card) {
        switch (op) {
            case OPEN_PULL_REQUEST -> {
                String title = text(args.title(), "title", LayerVersionTextLimits.PR_TITLE_MAX_BYTES);
                if (title == null) {
                    return "title is required — the Pull Request's title, which reviewers see in the list";
                }
                card.put("title", title);
                card.put("description", text(args.description(), "description",
                        LayerVersionTextLimits.PR_DESCRIPTION_MAX_BYTES));
                card.put("entries", entries(args.entries()));
            }
            case EDIT_BRANCH -> {
                String name = text(args.branchName(), "branchName", LayerVersionTextLimits.BRANCH_NAME_MAX_BYTES);
                String message = text(args.message(), "message", LayerVersionTextLimits.MESSAGE_MAX_BYTES);
                if (name == null && message == null) {
                    return "branchName or message is required — what to change on the Branch";
                }
                if (name != null && MAIN_BRANCH_NAME.equalsIgnoreCase(name)) {
                    throw new BusinessException(ExceptionMessage.INVALID_INPUT, "main is not a Branch name");
                }
                card.put("newBranchName", name);
                card.put("message", message);
            }
            case DISCARD_CHANGES -> {
                List<String> entries = entries(args.entries());
                if (entries == null) {
                    return "entries is required — the entryKey values to put back as they were, from ReadVersions "
                            + "view diffMain";
                }
                card.put("entries", entries);
            }
            case MERGE -> card.put("entries", entries(args.entries()));
            case REVIEW_PULL_REQUEST -> {
                SlReviewVerdict verdict = verdictOf(args.verdict());
                String comment = prose(args.comment(), "comment");
                // 화면도 이유 없는 변경 요청을 받지 않는다 — 제안자가 무엇을 고칠지 읽는 것은 이것뿐이다.
                if (verdict == SlReviewVerdict.CHANGES_REQUESTED && comment == null) {
                    return "comment is required with CHANGES_REQUESTED — what the proposer must change";
                }
                card.put("verdict", verdict.name());
                card.put("comment", comment);
            }
            case DECLINE_PULL_REQUEST -> {
                String reason = prose(args.reason(), "reason");
                if (reason == null) {
                    return "reason is required — why it is closed without merging; the proposer reads it";
                }
                card.put("reason", reason);
            }
            case REBASE_BRANCH -> card.put("resolutions", resolutions(args.resolutions()));
            case CREATE_MAIN -> card.put("message", text(args.message(), "message",
                    LayerVersionTextLimits.MESSAGE_MAX_BYTES));
            default -> {
            }
        }
        return null;
    }

    private String createMain(ToolState state, Map<String, Object> card) {
        Long universeId = UniverseScope.universeIdOf(state, settingService);
        if (universeId == null) {
            throw new Refused(ToolResponse.NOT_CONFIGURED, UniverseScope.reason(state));
        }
        requireApprover("Creating main");
        if (mainOf(universeId) != null) {
            return "This Universe already has main — main changes only by merging a Pull Request; op createMain only "
                    + "makes the first main of a Universe that has none";
        }
        card.put("kind", "branch");
        card.put("act", Op.CREATE_MAIN.act);
        card.put("universeId", universeId);
        card.put("branchName", MAIN_BRANCH_NAME);
        return null;
    }

    private String onVersion(ToolState state, Op op, BranchCardArgs args, Map<String, Object> card) {
        Long id = args.versionId();
        LayerVersion v = versionRepository.findById(id).orElse(null);
        if (v == null) {
            return "No version " + id + source(op);
        }
        // 컨트롤러를 거쳐야 대화한 사람의 Universe 밖의 versionId 가 막힌다 — 화면의 requireOwnVersion 과 같은 판정이다.
        LayerVersion main = mainOf(v.getUniverseId());
        boolean mainLine = MAIN_BRANCH_NAME.equals(v.getBranchName());
        LayerVersionStatus status = v.getStatus();
        String refusal = null;
        String kind = "branch";
        switch (op) {
            case SWITCH_BRANCH -> {
                if (!LIVE.contains(status)) {
                    refusal = v.getBranchName() + " is no longer open (status " + status + ")"
                            + (status == LayerVersionStatus.CLOSED ? " — op reopenBranch first" : "") + FROM_READ;
                } else if (Objects.equals(id, state.getVersionId())) {
                    refusal = "This conversation is already on " + v.getBranchName();
                }
            }
            case OPEN_PULL_REQUEST -> {
                requireEditor();
                refusal = activeBranch(v, "open a Pull Request on");
                if (refusal == null) {
                    refusal = pullRequestEntries(id, card);
                }
            }
            case WITHDRAW_PULL_REQUEST -> {
                requireEditor();
                if (status != LayerVersionStatus.PR_OPEN) {
                    refusal = "versionId " + id + " has no open Pull Request (status " + status
                            + ") — take one from ReadVersions view pullRequests";
                } else {
                    // 거두는 것은 제안자만이다 — 남의 것은 Maintainer 가 op declinePullRequest 로 닫는다.
                    reviews.requireProposerToCancel(v);
                    card.put("title", v.getPrTitle());
                }
            }
            case CLOSE_BRANCH -> {
                requireEditor();
                refusal = activeBranch(v, "close");
            }
            case REOPEN_BRANCH -> {
                requireEditor();
                refusal = reopenRefusal(v);
            }
            case MERGE -> {
                if (status == LayerVersionStatus.PR_OPEN) {
                    kind = "pull-request";
                    requireCurator();
                    refusal = pullRequestRefusal(op, v, card);
                } else {
                    requireEditor();
                    refusal = activeBranch(v, "merge");
                    if (refusal == null) {
                        refusal = mergeRefusal(v, main, card);
                    }
                }
            }
            case REVIEW_PULL_REQUEST, DECLINE_PULL_REQUEST -> {
                kind = "pull-request";
                requireCurator();
                refusal = pullRequestRefusal(op, v, card);
            }
            case EDIT_BRANCH -> {
                requireEditor();
                refusal = activeBranch(v, "edit");
                if (refusal == null) {
                    refusal = editRefusal(v, card);
                }
            }
            case DISCARD_CHANGES -> {
                requireEditor();
                refusal = activeBranch(v, "put changes back on");
                if (refusal == null) {
                    @SuppressWarnings("unchecked")
                    List<String> asked = (List<String>) card.get("entries");
                    List<String> unknown = new ArrayList<>(asked);
                    unknown.removeAll(changedKeys(conflictsOf(id)));
                    if (!unknown.isEmpty()) {
                        refusal = "Not among this Branch's changes: " + unknown
                                + " — use entryKey values from ReadVersions view diffMain";
                    }
                }
            }
            case REBASE_BRANCH -> {
                requireEditor();
                refusal = activeBranch(v, "rebase");
                if (refusal == null) {
                    refusal = rebaseRefusal(v, main, card);
                }
            }
            case REVERT_MAIN -> {
                requireApprover("Reverting main");
                if (!mainLine) {
                    refusal = "versionId " + id + " is not a main commit — take one from ReadVersions view history";
                } else if (main != null && main.getVersionId().equals(id)) {
                    refusal = "versionId " + id + " is the current main — revert to an earlier commit from "
                            + "ReadVersions view history";
                }
            }
            case DELETE_VERSION -> {
                requireEditor();
                if (mainLine) {
                    // main 의 옛 commit 을 지우는 것은 이력을 지우는 일이라 승인자 몫이다 — 화면과 같은 판정이다.
                    requireApprover("Deleting a main commit");
                }
                refusal = deleteRefusal(v);
            }
            default -> throw new IllegalStateException(op.wire);
        }
        if (refusal != null) {
            return refusal;
        }
        Map<String, Object> head = new LinkedHashMap<>();
        head.put("kind", kind);
        head.put("act", op.act);
        head.put("versionId", id);
        head.put("branchName", v.getBranchName());
        if ("branch".equals(kind)) {
            // 카드는 main 의 commit 을 이 값으로 알아본다 — 옛 main commit 의 상태(MERGED)는 merge 된 Branch 와 갈리지 않는다.
            head.put("status", mainLine && (op == Op.DELETE_VERSION || op == Op.REVERT_MAIN) ? "MAIN"
                    : status.name());
        }
        head.putAll(card);
        card.clear();
        card.putAll(head);
        return null;
    }

    private static String activeBranch(LayerVersion v, String verb) {
        if (MAIN_BRANCH_NAME.equals(v.getBranchName())) {
            return "main is not a Branch — no one can " + verb + " it" + FROM_READ;
        }
        if (v.getStatus() == LayerVersionStatus.ACTIVE) {
            return null;
        }
        String why = switch (v.getStatus()) {
            case PR_OPEN -> " — it has an open Pull Request, which freezes it: its proposer withdraws it with "
                    + "op withdrawPullRequest first";
            case CLOSED -> " — op reopenBranch first";
            default -> FROM_READ;
        };
        return "Only an open Branch (status ACTIVE) can be acted on this way; " + v.getBranchName() + " is "
                + v.getStatus() + why;
    }

    // 화면처럼 바뀐 항목에서 고른다 — 고르지 않았으면 고를 수 있는 것 전부다(Tool Tuning 은 main 에 오르지 않아 고를 수 없다).
    private String pullRequestEntries(Long id, Map<String, Object> card) {
        @SuppressWarnings("unchecked")
        List<String> asked = (List<String>) card.get("entries");
        String tuning = DiffCategory.TOOL_TUNING.getValue() + ":";
        if (asked != null) {
            List<String> tuned = asked.stream().filter(k -> k.startsWith(tuning)).toList();
            return tuned.isEmpty() ? null : "Tool Tuning stays on its Branch and never reaches main, so a Pull Request "
                    + "cannot carry it: " + tuned;
        }
        List<String> all = changedKeys(conflictsOf(id)).stream().filter(k -> !k.startsWith(tuning)).toList();
        if (all.isEmpty()) {
            return "This Branch changes nothing a Pull Request can carry";
        }
        card.put("entries", all);
        return null;
    }

    private String reopenRefusal(LayerVersion v) {
        if (MAIN_BRANCH_NAME.equals(v.getBranchName())) {
            return "main is not a Branch" + FROM_READ;
        }
        if (v.getStatus() != LayerVersionStatus.CLOSED) {
            return "Only a closed Branch is reopened; " + v.getBranchName() + " is " + v.getStatus();
        }
        // Maintainer 가 닫은 PR 은 그 제안자만 다시 연다 — 닫기의 답을 받은 사람이 고칠지 정한다.
        reviews.requireProposerToReopen(v.getVersionId());
        if (v.getSourceVersionId() == null || !versionRepository.existsById(v.getSourceVersionId())) {
            return "The version " + v.getBranchName() + " was opened from has been deleted, so it cannot be reopened — "
                    + "open a new Branch from main instead";
        }
        // 저장과 같은 판정이다 — 대소문자만 다른 옛 짝은 다시 열기를 막지 않는다.
        String taken = nameTakenBy(v.getUniverseId(), v.getBranchName(), v.getVersionId());
        return taken == null ? null : "Another open Branch now has the name " + v.getBranchName() + " (versionId "
                + taken + ") — close or rename that one first";
    }

    private String mergeRefusal(LayerVersion v, LayerVersion main, Map<String, Object> card) {
        Long id = v.getVersionId();
        @SuppressWarnings("unchecked")
        List<String> entries = (List<String>) card.get("entries");
        // 빈 main 의 첫 들여오기는 설치 흐름이라 승인 없이 Branch 통째로 든다 — 화면도 이때 이 길만 연다.
        if (main != null && !tables.existsByVersionId(main.getVersionId())) {
            if (entries != null) {
                return "main has no Semantic Table yet, so this is the first import: it merges the whole Branch, "
                        + "and entries cannot be chosen";
            }
            if (!main.getVersionId().equals(v.getSourceVersionId())) {
                return "main changed since " + v.getBranchName() + " was opened — op rebaseBranch first";
            }
            if (!tables.existsByVersionId(id)) {
                return v.getBranchName() + " holds no imported Semantic Table, so it is not a first import — open a "
                        + "Pull Request with op openPullRequest instead";
            }
            card.put("mode", "first-import");
        } else {
            // 바로 들이는 것은 Maintainer 뿐이고 오너 요건·변경 요청이 서야 한다 — 서버가 이 merge 에서 재는 것과 같은 판정이다.
            reviews.requireDirectlyMergeable(id, entries == null ? List.of() : entries);
            card.put("mode", entries == null ? "direct" : "partial");
        }
        ConflictCheckResult conflicts = conflictsOf(id);
        if (changedKeys(conflicts).isEmpty()) {
            return v.getBranchName() + " changes nothing against main";
        }
        card.put("conflicts", conflictKeys(conflicts));
        mergeImpact(id, entries, conflicts, card);
        return null;
    }

    private String pullRequestRefusal(Op op, LayerVersion v, Map<String, Object> card) {
        Long id = v.getVersionId();
        if (v.getStatus() != LayerVersionStatus.PR_OPEN) {
            return "versionId " + id + " is not an open Pull Request (status " + v.getStatus() + ")" + source(op);
        }
        SlReviewService.ReviewStatus status = dataOf(versions.reviewStatus(id)).value();
        // 화면이 그 손잡이를 끄는 자리와 같은 판정이다 — 누를 수 없는 카드는 세우지 않는다.
        switch (op) {
            case REVIEW_PULL_REQUEST -> {
                if (!status.canReview()) {
                    return "This person cannot review this Pull Request: its proposer cannot, and anyone else must be a "
                            + "Semantic Layer Approver or Maintainer or an Owner of a Semantic Table it changes";
                }
            }
            case DECLINE_PULL_REQUEST -> {
                if (!status.canDecline()) {
                    return "Only a Semantic Layer Maintainer who did not propose it closes a Pull Request without "
                            + "merging; its proposer withdraws it with op withdrawPullRequest instead";
                }
            }
            default -> {
                @SuppressWarnings("unchecked")
                List<String> entries = (List<String>) card.get("entries");
                // 부분 merge 는 고른 항목으로 Semantic Table Owner 요건을 다시 잰다 — 전체의 canMerge 로 거르면 들일 수 있는 것도 막힌다.
                reviews.requireMergeable(id, entries);
                ConflictCheckResult conflicts = conflictsOf(id);
                List<String> keys = conflictKeys(conflicts);
                if (!keys.isEmpty()) {
                    card.put("conflicts", keys);
                }
                mergeImpact(id, entries, conflicts, card);
            }
        }
        card.put("title", v.getPrTitle());
        card.put("approvals", status.approvals());
        card.put("requiredApprovals", status.requiredApprovals());
        return null;
    }

    // merge 화면이 누르기 전에 보이는 것 — 지워지는 정의를 Gold SQL 이 참조하는 Eval Case, Branch 가 들이는 검증 issue.
    private void mergeImpact(Long id, List<String> entries, ConflictCheckResult conflicts, Map<String, Object> card) {
        EvalCaseMergeCascadeDto cascade;
        if (entries == null) {
            cascade = conflicts == null ? null : conflicts.getEvalCaseCascadePreview();
        } else {
            PartialMergeRequest request = new PartialMergeRequest();
            request.setSelectedEntries(entries);
            cascade = dataOf(versions.previewEvalCaseCascade(id, request));
        }
        if (cascade != null && !cascade.isEmpty()) {
            // 영향은 main 에서 잰다 — 번호도 main 의 것이라 그렇게 적는다. 대화의 Branch 번호와 다를 수 있다.
            card.put("affectedTests", cascade.getAffected().stream()
                    .filter(t -> !Boolean.TRUE.equals(t.getFixedInBranch()))
                    .map(t -> "main #" + t.getDisplayNo() + " " + Objects.toString(t.getInputQuestion(), "")
                            + " — " + Objects.toString(t.getReason(), ""))
                    .toList());
        }
        List<String> introduced = SemanticLayerOps.issueLines(dataOf(versions.previewMergeValidation(id)));
        if (!introduced.isEmpty()) {
            card.put("validationIssues", introduced);
        }
    }

    private String editRefusal(LayerVersion v, Map<String, Object> card) {
        String name = card.get("newBranchName") instanceof String n ? n : v.getBranchName();
        // 저장은 두 칸을 함께 쓴다 — 주지 않은 칸은 지금 값으로 채워야 지워지지 않는다.
        String message = card.get("message") instanceof String m ? m : v.getMessage();
        if (name.equals(v.getBranchName()) && Objects.equals(message, v.getMessage())) {
            throw new Refused(ToolResponse.NO_OP_EDIT, "These values are already set — nothing to change");
        }
        if (!name.equals(v.getBranchName())) {
            LayerVersion taken = versionRepository.findByUniverseIdAndBranchNameNotAndStatusInOrderByCreatedAtDesc(
                            v.getUniverseId(), MAIN_BRANCH_NAME, LIVE).stream()
                    .filter(other -> !other.getVersionId().equals(v.getVersionId())
                            && name.equalsIgnoreCase(other.getBranchName()))
                    .findFirst().orElse(null);
            if (taken != null) {
                return "Another open Branch already has the name " + taken.getBranchName() + " (versionId "
                        + taken.getVersionId() + ") — names that differ only in case are the same name";
            }
        }
        card.put("newBranchName", name);
        card.put("message", message);
        card.put("currentMessage", v.getMessage());
        return null;
    }

    private String rebaseRefusal(LayerVersion v, LayerVersion main, Map<String, Object> card) {
        if (v.getSourceVersionId() == null) {
            return v.getBranchName() + " records no version it was opened from, so it cannot be rebased";
        }
        if (main != null && main.getVersionId().equals(v.getSourceVersionId())) {
            return v.getBranchName() + " already stands on the current main — nothing to rebase";
        }
        ConflictCheckResult conflicts = conflictsOf(v.getVersionId());
        List<String> keys = conflictKeys(conflicts);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> resolutions = (List<Map<String, Object>>) card.get("resolutions");
        if (resolutions != null) {
            List<String> stray = resolutions.stream().map(r -> (String) r.get("entryKey"))
                    .filter(k -> !keys.contains(k)).distinct().toList();
            if (!stray.isEmpty()) {
                return "Not a current conflict: " + stray + ". Conflicts now: " + keys;
            }
        }
        card.put("conflicts", keys);
        return null;
    }

    private String deleteRefusal(LayerVersion v) {
        if (v.getStatus() == LayerVersionStatus.SNAPSHOT) {
            return "versionId " + v.getVersionId() + " is not a Branch or a main commit" + FROM_READ;
        }
        if (MAIN_BRANCH_NAME.equals(v.getBranchName()) && v.getStatus() == LayerVersionStatus.ACTIVE) {
            return "versionId " + v.getVersionId() + " is the current main, which is never deleted";
        }
        // 지우면 PR 기록이 판정과 함께 사라진다 — 제안자가 모르는 채로 닫기를 대신하게 된다.
        if (v.getStatus() == LayerVersionStatus.PR_OPEN) {
            return v.getBranchName() + " has an open Pull Request — its proposer withdraws it, or a Semantic Layer "
                    + "Maintainer declines it, before it is deleted";
        }
        List<String> forked = versionRepository.findBySourceVersionIdAndBranchNameNotAndStatusIn(
                v.getVersionId(), MAIN_BRANCH_NAME, LIVE).stream().map(LayerVersion::getBranchName).toList();
        return forked.isEmpty() ? null : "Open Branches were opened from this version, and their merges measure "
                + "against it: " + forked + " — merge, rebase or close them first";
    }

    private String nameTakenBy(Long universeId, String name, Long self) {
        return versionRepository.findByUniverseIdAndBranchNameAndStatusIn(universeId, name, LIVE).stream()
                .map(LayerVersion::getVersionId).filter(other -> !other.equals(self)).findFirst()
                .map(String::valueOf).orElse(null);
    }

    // 범위 검사를 겸한다 — 다른 Universe 면 컨트롤러가 거절한다. main 이 아직 없으면 null.
    private LayerVersion mainOf(Long universeId) {
        try {
            return dataOf(versions.getMainVersion(universeId));
        } catch (BusinessException e) {
            if (e.getHttpStatus() == HttpStatus.NOT_FOUND) {
                return null;
            }
            throw e;
        }
    }

    private ConflictCheckResult conflictsOf(Long id) {
        return dataOf(versions.checkConflicts(id));
    }

    private static List<String> changedKeys(ConflictCheckResult conflicts) {
        SlDiffResult diff = conflicts == null ? null : conflicts.getBranchDiff();
        if (diff == null || diff.getEntries() == null) {
            return List.of();
        }
        return diff.getEntries().stream().map(SlDiffResult.DiffEntry::getEntryKey).filter(Objects::nonNull).toList();
    }

    private static List<String> conflictKeys(ConflictCheckResult conflicts) {
        if (conflicts == null || conflicts.getConflicts() == null) {
            return List.of();
        }
        return conflicts.getConflicts().stream()
                .map(c -> c.getEntryKey() != null ? c.getEntryKey() : c.getCategory() + ":" + c.getName())
                .toList();
    }

    // 컨트롤러의 requireEditor 와 같은 줄 — 화면은 이 역할 없이는 손잡이를 세우지 않는다.
    private static void requireEditor() {
        if (!AuthContext.hasRole(QuviRole.SL_EDITOR)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "Branches and Pull Requests are handled by a Semantic Layer Editor, and this person is not one");
        }
    }

    // 접기 전 세 Pull Request 도구는 curator 에게만 실렸다 — EditVersions 는 Auditor 에게도 실리니 이 op 들은 여기서 잰다.
    private static void requireCurator() {
        if (!AuthContext.hasAnyRole(QuviRole.CURATORS)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "Reviewing, declining or merging a Pull Request takes a Semantic Layer role, Universe Admin or "
                            + "System Admin, and this person has none");
        }
    }

    private static void requireApprover(String what) {
        if (!AuthContext.hasRole(QuviRole.SL_APPROVER)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    what + " takes a Semantic Layer Approver or Maintainer, and this person is neither");
        }
    }

    private static String source(Op op) {
        return switch (op) {
            case WITHDRAW_PULL_REQUEST, REVIEW_PULL_REQUEST, DECLINE_PULL_REQUEST ->
                    " — the Pull Request's versionId from ReadVersions view pullRequests";
            case MERGE -> " — a Pull Request's versionId from ReadVersions view pullRequests, or a Branch's from view "
                    + "branches";
            case REVERT_MAIN -> " — a main commit's versionId from ReadVersions view history";
            case DELETE_VERSION -> " — a Branch's versionId from ReadVersions view branches, or an earlier main "
                    + "commit's from view history";
            default -> FROM_READ;
        };
    }

    private static String text(String value, String field, int maxBytes) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.strip();
        if (trimmed.getBytes(StandardCharsets.UTF_8).length > maxBytes) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    field + " is longer than " + maxBytes + " bytes of UTF-8");
        }
        return trimmed;
    }

    private static SlReviewVerdict verdictOf(String value) {
        if (value != null) {
            String v = value.strip().toUpperCase(Locale.ROOT);
            if (SlReviewVerdict.APPROVED.name().equals(v) || SlReviewVerdict.CHANGES_REQUESTED.name().equals(v)) {
                return SlReviewVerdict.valueOf(v);
            }
        }
        throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                "verdict must be APPROVED or CHANGES_REQUESTED");
    }

    // 판정 말과 닫는 이유는 화면처럼 글자 수로 잰다.
    private static String prose(String value, String field) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.strip();
        if (trimmed.length() > MAX_TEXT) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    field + " is longer than " + MAX_TEXT + " characters");
        }
        return trimmed;
    }

    private static List<String> entries(List<String> given) {
        if (given == null || given.isEmpty()) {
            return null;
        }
        LinkedHashSet<String> keys = new LinkedHashSet<>();
        for (String k : given) {
            if (k != null && !k.isBlank()) {
                keys.add(k.strip());
            }
        }
        if (keys.size() > MAX_ENTRIES) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "entries holds at most " + MAX_ENTRIES + " entryKeys");
        }
        return keys.isEmpty() ? null : List.copyOf(keys);
    }

    private static List<Map<String, Object>> resolutions(List<BranchCardArgs.Resolution> given) {
        if (given == null || given.isEmpty()) {
            return null;
        }
        if (given.size() > MAX_RESOLUTIONS) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "resolutions holds at most " + MAX_RESOLUTIONS + " items");
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (BranchCardArgs.Resolution r : given) {
            String choice = r == null || r.choice() == null ? null : r.choice().strip().toLowerCase(Locale.ROOT);
            if (r == null || r.entryKey() == null || r.entryKey().isBlank() || r.field() == null
                    || r.field().isBlank() || !("ours".equals(choice) || "theirs".equals(choice))) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "each resolution needs entryKey and field from ReadVersions view conflicts, and choice ours "
                                + "(keep the Branch's value) or theirs (take main's)");
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("entryKey", r.entryKey().strip());
            m.put("field", r.field().strip());
            m.put("choice", choice);
            out.add(m);
        }
        return out;
    }

    private static <T> T dataOf(ResponseEntity<? extends BaseResponse<T>> response) {
        return response == null || response.getBody() == null ? null : response.getBody().getData();
    }

    /** 카드를 세우지 않는 까닭이 PRECONDITION_NOT_MET 이 아닌 것. */
    private static final class Refused extends RuntimeException {
        private final String code;

        Refused(String code, String message) {
            super(message, null, false, false);
            this.code = code;
        }
    }
}
