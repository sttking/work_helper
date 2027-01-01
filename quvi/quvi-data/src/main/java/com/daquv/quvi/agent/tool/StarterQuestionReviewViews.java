package com.daquv.quvi.agent.tool;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.agent.tool.dto.StarterQuestionViewArgs;
import com.daquv.quvi.agent.tool.settings.SettingAction;
import com.daquv.quvi.agent.tool.settings.SettingField;
import com.daquv.quvi.dto.starterquestion.UtteranceReviewDto;
import com.daquv.quvi.service.starterquestion.StarterQuestionAuthoringViewService;
import com.daquv.quvi.service.starterquestion.UtteranceDrawStore;
import com.daquv.quvi.service.tool.ToolResponse;

/**
 * ReadStarterQuestions area starterQuestionCandidates 의 view 다섯 — Starter Questions 화면의 검토가 후보 목록 밖에 보이는 것(마지막 수확의
 * 기록, 검토 전에 걸러진 문장, 질문한 사람들, 판정이 사람과 맞은 정도)과 수확의 질문 평가가 보는 예시를 그 화면과 같은 service 로. 읽지 못한 목록은 비었다고 하지 않고
 * 읽지 못했다고 답한다.
 */
public class StarterQuestionReviewViews implements SettingAreaPart {

    static final String LAST_HARVEST = "lastHarvest";
    static final String LEFT_OUT = "leftOut";
    static final String USERS = "users";
    static final String JUDGEMENT = "judgement";
    static final String RATING_EXAMPLES = "ratingExamples";
    private static final int DEFAULT_LIMIT = 50;
    private static final int MAX_LIMIT = 200;

    private final StarterQuestionAuthoringViewService viewService;

    public StarterQuestionReviewViews(StarterQuestionAuthoringViewService viewService) {
        this.viewService = viewService;
    }

    @Override
    public String area() {
        return "starterQuestionCandidates";
    }

    @Override
    public List<SettingAction> views() {
        SettingField limit = SettingField.of("limit", "integer").note("Default " + DEFAULT_LIMIT + ", 1 to " + MAX_LIMIT);
        SettingField skip = SettingField.of("skip", "integer").note("The previous call's skip plus its shownCount; "
                + "default 0");
        return List.of(
                new SettingAction(LAST_HARVEST, "The latest harvest, dry runs and failures included: at, dryRun, "
                        + "status, reason, counts (how many turns and sentences each step kept, by step) and the "
                        + "sentences it picked with their fate; and lastCompletedAt, when the latest harvest that was "
                        + "not a dry run finished. harvest null: none has run yet.", List.of()),
                new SettingAction(LEFT_OUT, "The sentences a harvest left out before a person reviewed them, those "
                        + "nobody has marked first, then newest first: id (the id op mark takes), kind, sentence, "
                        + "original (before its dates were rewritten), askers, fate (why it was left out), score, "
                        + "duplicateOf, at, promptVersion, model, and marks (people's RIGHT or WRONG on leaving "
                        + "it out). Returns total, shownCount, truncated and items. A person says whether each was "
                        + "right; op mark keeps it and moves the sentence behind the unmarked ones, so after a "
                        + "mark read again from skip 0.",
                        List.of(limit, skip)),
                new SettingAction(USERS, "The people whose chat turns harvest read, with how many candidates each "
                        + "authored and how many of those were approved and rejected, their mean score and whether "
                        + "harvest leaves them out (excluded).",
                        List.of(SettingField.of("from", "string").note("First day counted (YYYY-MM-DD), inclusive; "
                                        + "omit for no start"),
                                SettingField.of("to", "string").note("Last day counted (YYYY-MM-DD), inclusive; omit "
                                        + "for no end"))),
                new SettingAction(JUDGEMENT, "How often the harvest's judgement agreed with people, by prompt version "
                        + "and model: right and wrong (sentences it left out that people marked RIGHT or WRONG), "
                        + "approved and rejected (candidates it let through that people decided). For judging a change "
                        + "to the judgement's prompt.", List.of()),
                new SettingAction(RATING_EXAMPLES, "The sentences a harvest rates by: good (the operator's examples of "
                        + "good questions, approved candidates and left-out sentences people marked WRONG, should have "
                        + "been kept) and leftOut (sentences left out for a low judgement that people marked RIGHT).",
                        List.of()));
    }

    @Override
    public String view(ToolState state, Long universeId, String view, Map<String, Object> filters,
                       Integer offset) {
        if (RATING_EXAMPLES.equals(view)) {
            UtteranceDrawStore.RatingExamples examples = viewService.ratingExamples(universeId);
            return examples == null ? unreadable("examples a harvest rates by")
                    : ReadToolResponse.read(view, offset, () -> examples);
        }
        StarterQuestionViewArgs args = ReadToolResponse.bind(filters, StarterQuestionViewArgs.class);
        LocalDate from = date("from", args.from());
        LocalDate to = date("to", args.to());
        UtteranceReviewDto review = viewService.review(universeId, from, to);
        return switch (view) {
            case LAST_HARVEST -> ReadToolResponse.read(view, offset, () -> lastHarvest(review));
            case LEFT_OUT -> review.filtered() == null ? unreadable("left-out sentences")
                    : ReadToolResponse.read(view, offset, () -> leftOut(review.filtered(), args));
            case USERS -> review.users() == null ? unreadable("people harvest read")
                    : ReadToolResponse.read(view, offset, () -> Map.of("users", review.users()));
            default -> review.stats() == null ? unreadable("judgement's agreement")
                    : ReadToolResponse.read(view, offset, () -> Map.of("byPromptVersion", review.stats()));
        };
    }

    private static Map<String, Object> lastHarvest(UtteranceReviewDto review) {
        if (review.reportUnreadable()) {
            throw new ReadToolResponse.Rejected(ToolResponse.PRECONDITION_NOT_MET, "The latest harvest's record "
                    + "cannot be read now; it is unknown, not absent.");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("harvest", review.report());
        out.put("lastCompletedAt", review.lastCompletedAt());
        return out;
    }

    private static Map<String, Object> leftOut(List<UtteranceReviewDto.Filtered> all, StarterQuestionViewArgs args) {
        int limit = args.limit() == null ? DEFAULT_LIMIT : Math.max(1, Math.min(MAX_LIMIT, args.limit()));
        int skip = args.skip() == null ? 0 : Math.max(0, args.skip());
        int start = Math.min(skip, all.size());
        List<UtteranceReviewDto.Filtered> items = all.subList(start, Math.min(start + limit, all.size()));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", all.size());
        out.put("shownCount", items.size());
        out.put("truncated", start + items.size() < all.size());
        out.put("items", items);
        return out;
    }

    private static LocalDate date(String field, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value.strip());
        } catch (DateTimeParseException e) {
            throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT, field + " `" + value + "` is not a date "
                    + "(YYYY-MM-DD)");
        }
    }

    private static String unreadable(String what) {
        return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "The " + what + " of this Universe cannot be read "
                + "now; that is unknown, not empty.");
    }
}
