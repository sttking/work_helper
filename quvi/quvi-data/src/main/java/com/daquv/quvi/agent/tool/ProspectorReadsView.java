package com.daquv.quvi.agent.tool;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.ProspectorReadsArgs;
import com.daquv.quvi.agent.tool.settings.SettingAction;
import com.daquv.quvi.agent.tool.settings.SettingField;
import com.daquv.quvi.dto.prospector.ProspectorReads;
import com.daquv.quvi.service.prospector.ProspectorReadsService;
import com.daquv.quvi.service.prospector.ProspectorSettingsService;

/** ReadProspector area prospector view reads — Prospector 화면의 Reads 탭을, 그 화면을 여는 사람에게 같은 거르기와 같은 service 로. */
public class ProspectorReadsView implements SettingAreaPart {

    static final String VIEW = "reads";
    // 화면의 기간 고름과 같은 값만 받는다 — 0 은 기간 없이.
    private static final Set<Integer> DAYS = Set.of(1, 7, 30, 0);
    private static final int DEFAULT_DAYS = 7;
    private static final int DEFAULT_LIMIT = 50;
    private static final int MAX_LIMIT = 200;
    // 어느 turn 인지 알아볼 만큼만 — 본문은 GetWorkflowTrace 가 준다.
    private static final int MAX_QUESTION_CHARS = 200;
    // READING 은 끝이 적히지 않은 읽기라 화면의 거르기에도 없다.
    private static final List<ProspectorReads.Result> FILTERS = List.of(ProspectorReads.Result.READ,
            ProspectorReads.Result.FAILED, ProspectorReads.Result.SKIPPED);

    private final ProspectorReadsService readsService;
    private final ProspectorSettingsService settingsService;

    public ProspectorReadsView(ProspectorReadsService readsService, ProspectorSettingsService settingsService) {
        this.readsService = readsService;
        this.settingsService = settingsService;
    }

    @Override
    public String area() {
        return "prospector";
    }

    @Override
    public List<SettingAction> views() {
        return List.of(new SettingAction(VIEW, "The finished turns Prospector picked in this Universe and what each read "
                + "came to (read, failed or skipped), newest first, as the Prospector screen's Reads tab shows them — "
                + "to see what Prospector does and costs, or why a turn left no Suggestion; ListWorkflows with "
                + "workflowType PROSPECTOR finds the same runs as plain Workflows, without the read record. Reads made "
                + "only for Anomaly Watch's Detections are not listed. Returns one page: universeDefaultOn (false: "
                + "Prospector is off in this Universe's default, so an empty list does not mean nothing was worth "
                + "reading), total (matching reads), shownCount, truncated, tokens (summed over every match, not only "
                + "this page), capped (true: only the most recent 10000 runs of the period were looked at, so total and "
                + "tokens undercount), waiting (Suggestions Prospector left that nobody has judged yet — read them with "
                + "ListSuggestions), and items with runId (Prospector's own Workflow — open it with GetWorkflowTrace to "
                + "see the read), sourceWorkflowId (the turn it read), readAt, asker, question (first 200 characters), "
                + "why (why the turn entered the read scope: SIGNALLED, EDITED, VOC or ALL), result (READ, FAILED, "
                + "SKIPPED, or READING while it is still running), skip (ASKER_GONE or ASKER_LEFT_UNIVERSE: the turn "
                + "cannot be read as its asker), error, model (the LLM actually called; null when it ended before "
                + "calling one), tokens and suggestions (how many Suggestions it left).",
                List.of(SettingField.of("result", "string").oneOf(FILTERS.stream().map(Enum::name).toList())
                                .note("Omit for every read, those still running included"),
                        SettingField.of("days", "integer").oneOf(List.of("1", "7", "30", "0")).note("Reads started in "
                                + "the last N days, default " + DEFAULT_DAYS + "; 0 for no period"),
                        SettingField.of("asker", "string").note("Part of the asker's user ID, case-insensitive"),
                        SettingField.of("limit", "integer").note("Default " + DEFAULT_LIMIT + ", 1 to " + MAX_LIMIT),
                        SettingField.of("page", "integer").note("0-based page of limit reads, default 0; read the next "
                                + "one while truncated is true"))));
    }

    @Override
    public String view(ToolState state, Long universeId, String view, Map<String, Object> filters,
                       Integer offset) {
        ProspectorReadsArgs args = ReadToolResponse.bind(filters, ProspectorReadsArgs.class);
        ProspectorReads.Result result = null;
        if (args.result() != null && !args.result().isBlank()) {
            try {
                result = ProspectorReads.Result.valueOf(args.result().trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                result = null;
            }
            if (result == null || !FILTERS.contains(result)) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "result `" + args.result() + "` is not one of "
                        + FILTERS + "; omit it for every read");
            }
        }
        int days = args.days() == null ? DEFAULT_DAYS : args.days();
        if (!DAYS.contains(days)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "days is one of 1, 7, 30 or 0 (no period)");
        }
        int limit = args.limit() == null ? DEFAULT_LIMIT : Math.max(1, Math.min(args.limit(), MAX_LIMIT));
        int page = args.page() == null ? 0 : Math.max(0, args.page());
        ProspectorReads.Result wanted = result;
        return ReadToolResponse.read(VIEW, offset, () -> read(universeId, wanted, days, args.asker(), page, limit));
    }

    private Map<String, Object> read(Long universeId, ProspectorReads.Result result, int days, String asker, int page,
                                     int limit) {
        ProspectorReads.Page found = readsService.list(universeId, result, days, asker, page, limit);
        List<Map<String, Object>> items = new ArrayList<>(found.items().size());
        for (ProspectorReads.Item item : found.items()) {
            items.add(row(item));
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("universeDefaultOn", settingsService.readDefault(universeId).enabled());
        data.put("total", found.total());
        data.put("shownCount", items.size());
        data.put("truncated", (long) found.page() * found.size() + items.size() < found.total());
        data.put("page", found.page());
        data.put("limit", found.size());
        data.put("tokens", found.tokens());
        data.put("capped", found.capped());
        data.put("waiting", found.waiting());
        data.put("items", items);
        return data;
    }

    private static Map<String, Object> row(ProspectorReads.Item item) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("runId", item.runId());
        row.put("sourceWorkflowId", item.sourceWorkflowId());
        row.put("readAt", item.readAt());
        row.put("asker", item.asker());
        String question = item.question();
        row.put("question", question != null && question.length() > MAX_QUESTION_CHARS
                ? question.substring(0, MAX_QUESTION_CHARS) : question);
        row.put("why", item.why());
        row.put("result", item.result());
        row.put("skip", item.skip());
        row.put("error", item.error());
        row.put("model", item.model());
        row.put("tokens", item.tokens());
        row.put("suggestions", item.suggestions());
        return row;
    }
}
