package com.daquv.quvi.agent.tool;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.nl2sql.tool.dto.SuggestAddEvalCaseArgs;
import com.daquv.quvi.agent.tool.dto.ReviewSuggestionArgs;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.suggestion.AgentSuggestionService;
import com.daquv.quvi.service.suggestion.GoldSqlRunCheck;
import com.daquv.quvi.service.suggestion.SuggestionReviewService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import org.springframework.http.HttpStatus;

/**
 * ReviewSuggestion — 답하는 agent 가 남긴 Suggestion 하나를 판정 카드로 세운다. 아무것도 쓰지도 닫지도 않는다: [반영] 을 누른
 * 사람이 그 편집을 이 대화의 Branch 에 실행하고, [버림] 을 누른 사람이 닫는다. 모델은 버릴 사유를 카드에 채워 둘 수 있을 뿐,
 * 운영자의 말을 해석해 판정을 남기는 길은 없다. preview 는 카드를 세우지 않고 카드가 보일 내용이나 Gold SQL 의 실행만 읽는다.
 */
public class ReviewSuggestionHandler extends AbstractToolHandler<ToolState, ReviewSuggestionArgs> {

    private static final TypeReference<Map<String, Object>> RESPONSE = new TypeReference<>() {};

    private static final String PREVIEW_CHANGES = "changes";
    private static final String PREVIEW_GOLD_SQL = "goldSql";
    private static final List<String> PREVIEWS = List.of(PREVIEW_CHANGES, PREVIEW_GOLD_SQL);

    private final SuggestionReviewService reviewService;
    private final SettingService settingService;
    private final SuggestionTargetReader targetReader;
    private final SuggestAddEvalCaseHandler evalCaseCard;
    private final SuggestEditEvalCaseHandler evalCaseEditCard;
    private final SuggestDeleteEvalCaseHandler evalCaseDeleteCard;
    private final GoldSqlRunCheck goldSqlRunCheck;

    /**
     * @param evalCaseCard Eval Case Suggestion 의 카드를 세운다 — 같은 이름 도구의 카드와 같은 것이다. 고치기·지우기도 마찬가지다
     */
    public ReviewSuggestionHandler(SuggestionReviewService reviewService, SettingService settingService,
                                   SuggestionTargetReader targetReader,
                                   SuggestAddEvalCaseHandler evalCaseCard, SuggestEditEvalCaseHandler evalCaseEditCard,
                                   SuggestDeleteEvalCaseHandler evalCaseDeleteCard) {
        this(reviewService, settingService, targetReader, evalCaseCard, evalCaseEditCard, evalCaseDeleteCard, null);
    }

    /** @param goldSqlRunCheck null 이면 preview goldSql 은 NOT_CONFIGURED 로 답한다 */
    public ReviewSuggestionHandler(SuggestionReviewService reviewService, SettingService settingService,
                                   SuggestionTargetReader targetReader,
                                   SuggestAddEvalCaseHandler evalCaseCard, SuggestEditEvalCaseHandler evalCaseEditCard,
                                   SuggestDeleteEvalCaseHandler evalCaseDeleteCard, GoldSqlRunCheck goldSqlRunCheck) {
        super(ReviewSuggestionArgs.class);
        this.reviewService = reviewService;
        this.settingService = settingService;
        this.targetReader = targetReader;
        this.evalCaseCard = evalCaseCard;
        this.evalCaseEditCard = evalCaseEditCard;
        this.evalCaseDeleteCard = evalCaseDeleteCard;
        this.goldSqlRunCheck = goldSqlRunCheck;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.REVIEW_SUGGESTION.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, ReviewSuggestionArgs args) {
        if (args == null || args.id() == null || args.id().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "id is required — from ListSuggestions");
        }
        String preview = args.preview() == null || args.preview().isBlank() ? null : args.preview().strip();
        if (preview != null && !PREVIEWS.contains(preview)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "preview `" + preview + "` is not one of "
                    + PREVIEWS);
        }
        if (preview != null && (args.arguments() != null || args.dismissReason() != null)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "preview takes id only — it stands no card, so "
                    + "there is no argument to revise and no reason to fill. Nothing was read.");
        }
        Long universeId = UniverseScope.universeIdOf(state, settingService);
        if (universeId == null) {
            return UniverseScope.notConfigured(state);
        }
        if (preview == null) {
            return card(state, args, universeId, false);
        }
        try {
            return PREVIEW_GOLD_SQL.equals(preview) ? goldSql(state, universeId, args.id().trim())
                    : changes(state, args, universeId);
        } catch (BusinessException e) {
            HttpStatus status = e.getHttpStatus();
            if (status == null || status.is5xxServerError()) {
                throw e;
            }
            return ToolResponse.error(status == HttpStatus.FORBIDDEN || status == HttpStatus.UNAUTHORIZED
                    ? ToolResponse.NOT_AUTHORIZED : ToolResponse.INVALID_ARGUMENT, e.getMessage() + " Nothing was read.");
        }
    }

    // 카드가 세울 내용을 카드 없이 — 화면의 판정 카드 앞 보기가 부른다. 카드와 같은 길이라 지금 값 → 바꿀 값이 같다.
    private String changes(ToolState state, ReviewSuggestionArgs args, Long universeId) {
        if (!AuthContext.hasAnyRole(SuggestionReviewService.READERS)) {
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, "The Suggestion queue is read by a Semantic Layer "
                    + "role, Universe Admin, System Admin or Auditor. Nothing was read.");
        }
        String card = card(state, args, universeId, true);
        Map<String, Object> response;
        try {
            response = JsonMappers.DEFAULT.readValue(card, RESPONSE);
        } catch (JsonProcessingException e) {
            return card;
        }
        // 카드가 서지 않은 까닭(이미 판정됨·인자 부족)은 그대로 거절이다.
        if (!Boolean.TRUE.equals(response.get("success")) || !(response.get("data") instanceof Map<?, ?> data)
                || !(data.get("suggestion") instanceof Map<?, ?> suggestion)) {
            return card;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "Nothing was written or closed — this is what the card would show.");
        out.put("preview", PREVIEW_CHANGES);
        out.put("result", suggestion);
        return ToolResponse.success(out);
    }

    // 새 Eval Case Suggestion 의 Gold SQL 을 이 대화의 Branch 에서 돌려 본다 — 반영이 등록 전에 돌리는 것과 같은 길이다.
    private String goldSql(ToolState state, Long universeId, String id) {
        if (!AuthContext.hasAnyRole(SuggestionReviewService.JUDGES)) {
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, "Running a Suggestion's Gold SQL takes a Semantic "
                    + "Layer role, Universe Admin or System Admin — the people who judge it. Nothing was run.");
        }
        Suggestion s = reviewService.require(universeId, id);
        if (!AgentSuggestionService.isEvalCase(s)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Only a new Eval Case Suggestion has a Gold SQL; "
                    + "Suggestion " + s.id() + " is " + s.tool() + ". Nothing was run.");
        }
        if (goldSqlRunCheck == null) {
            return ToolResponse.error(ToolResponse.NOT_CONFIGURED, "Gold SQL cannot be run here");
        }
        Object gold = s.arguments() == null ? null : s.arguments().get("goldSql");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "Nothing was written — the Gold SQL ran as applying it would, and the first rows are shown.");
        out.put("preview", PREVIEW_GOLD_SQL);
        out.put("result", goldSqlRunCheck.run(universeId, AuthContext.getCurrentUserId(), state.getVersionId(),
                gold == null ? null : gold.toString()));
        return ToolResponse.success(out);
    }

    // preview 면 카드가 세울 내용만 읽는다 — 누를 사람이 없어도 된다.
    private String card(ToolState state, ReviewSuggestionArgs args, Long universeId, boolean preview) {
        Suggestion s;
        s = reviewService.require(universeId, args.id().trim());
        if (s.status() != Suggestion.Status.PENDING) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Suggestion " + s.id() + " is already "
                    + s.status() + (s.note() == null ? "" : " — " + s.note()) + ". A decided Suggestion is not decided again.");
        }
        // 판정은 사람의 것이라, 사람 없이 연 turn 에서는 카드를 세우지 않는다 — MCP 는 client 를 거쳐 사람에게 묻는다(MSF-C8).
        if (!preview && !state.hasScreenForCards()) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "Suggestion " + s.id() + " is judged by a "
                    + "person pressing [Apply] or [Dismiss] on the Suggestions screen of the operator console, and no "
                    + "person is in this turn, so nothing was changed or closed. Say in your result what a person "
                    + "should decide.");
        }
        Map<String, Object> arguments = args.arguments() != null && !args.arguments().isEmpty()
                ? new LinkedHashMap<>(args.arguments()) : new LinkedHashMap<>(s.arguments());

        if (AgentSuggestionService.isEvalCase(s)) {
            SuggestAddEvalCaseArgs typed;
            try {
                typed = JsonMappers.DEFAULT.convertValue(arguments, SuggestAddEvalCaseArgs.class);
            } catch (IllegalArgumentException e) {
                return ToolResponse.error(ToolResponse.ARGS_PARSE_ERROR, "arguments parse failed: " + e.getMessage());
            }
            return withDismissReason(evalCaseCard.card(state, EvalCaseCardFields.values(typed), s.reason(), s.said(),
                    s.id(), s.source()), args.dismissReason());
        }

        if (AgentSuggestionService.isEvalCaseEdit(s)) {
            return withDismissReason(evalCaseEditCard.reviewCard(state, arguments, s.reason(), s.said(), s.id(),
                    s.source()), args.dismissReason());
        }
        if (AgentSuggestionService.isEvalCaseDelete(s)) {
            return withDismissReason(evalCaseDeleteCard.reviewCard(state, arguments, s.reason(), s.said(), s.id(),
                    s.source()), args.dismissReason());
        }

        // 확인 플래그는 카드가 정한다 — 누른 사람에게서.
        arguments.remove("confirm");
        List<String> missing = AgentSuggestionService.missingTargets(s.tool(), arguments);
        if (missing == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Not an edit a Suggestion can name: " + s.tool());
        }
        if (!missing.isEmpty()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "arguments need " + missing
                    + " — the same arguments " + s.tool() + " takes");
        }
        SuggestionTargetReader.Snapshot now = targetReader.read(state, s.tool(), arguments);

        Map<String, Object> suggestion = new LinkedHashMap<>();
        suggestion.put("kind", "sl");
        suggestion.put("suggestionId", s.id());
        suggestion.put("source", s.source());
        suggestion.put("tool", s.tool());
        suggestion.put("place", s.place());
        // [반영] 은 이 대화가 선 Branch 에 쓴다 — 카드가 그 Branch 를 들고 간다.
        suggestion.put("versionId", state.getVersionId());
        suggestion.put("arguments", arguments);
        suggestion.put("changes", now.changes());
        if (now.note() != null) {
            suggestion.put("note", now.note());
        }
        suggestion.put("reason", s.reason());
        if (s.said() != null) {
            suggestion.put("said", s.said());
        }
        suggestion.put("context", s.context() == null ? List.of() : s.context());
        putDismissReason(suggestion, args.dismissReason());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("applied", false);
        data.put("suggestion", suggestion);
        data.put("message", "Nothing is changed or closed yet — the operator applies or dismisses it on the card "
                + "under this call. Wait for them to say so.");
        return ToolResponse.success(data);
    }

    // Eval Case 카드는 같은 이름 Suggest 도구의 카드를 그대로 쓴다 — 버릴 사유는 판정 카드에만 있는 칸이라 여기서 얹는다.
    private static String withDismissReason(String card, String dismissReason) {
        if (dismissReason == null || dismissReason.isBlank()) return card;
        Map<String, Object> response;
        try {
            response = JsonMappers.DEFAULT.readValue(card, RESPONSE);
        } catch (JsonProcessingException e) {
            return card;
        }
        if (!Boolean.TRUE.equals(response.get("success"))
                || !(response.get("data") instanceof Map<?, ?> data)
                || !(data.get("suggestion") instanceof Map<?, ?> suggestion)) {
            return card;
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> writable = (Map<String, Object>) suggestion;
        putDismissReason(writable, dismissReason);
        return ToolResponse.success(data);
    }

    private static void putDismissReason(Map<String, Object> suggestion, String dismissReason) {
        if (dismissReason != null && !dismissReason.isBlank()) {
            suggestion.put("dismissReason", dismissReason.trim());
        }
    }
}
