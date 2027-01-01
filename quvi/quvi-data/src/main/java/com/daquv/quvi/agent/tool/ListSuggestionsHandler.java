package com.daquv.quvi.agent.tool;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpStatus;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.ListSuggestionsArgs;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.dto.suggestion.SuggestionBatchDto;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.suggestion.SuggestionReviewService;
import com.daquv.quvi.service.user.UserNameService;

/**
 * ListSuggestions — 답하는 agent 가 남긴 편집 Suggestion 을 Suggestions 화면과 같은 서비스로 읽는다. 범위는 대화한 사람의
 * Universe 하나다 — 인자로 고르지 않는다.
 */
public class ListSuggestionsHandler extends AbstractToolHandler<ToolState, ListSuggestionsArgs> {

    private static final String LIST = "list";
    private static final String BATCHES = "batches";
    private static final String COUNTS = "counts";
    private static final String ONE = "one";
    private static final List<String> VIEWS = List.of(LIST, BATCHES, COUNTS, ONE);
    private static final Set<String> FILTERS = Set.of("status", "kind", "action", "source", "q");
    private static final Map<String, Set<String>> TAKES = Map.of(
            LIST, Set.of("status", "kind", "action", "source", "q", "sort", "batch", "loose", "limit", "offset"),
            BATCHES, Set.of("status", "kind", "action", "source", "q", "limit", "offset"),
            COUNTS, Set.of("status", "kind", "action", "source", "q", "batch", "loose"),
            ONE, Set.of("id"));
    private static final List<String> STATUSES = List.of("PENDING", "APPLIED", "DISMISSED");
    private static final List<String> KINDS = enumNames(Suggestion.Kind.values());
    private static final List<String> ACTIONS = enumNames(Suggestion.Action.values());
    private static final List<String> SOURCES = enumNames(Suggestion.Source.values());
    private static final List<String> SORTS = enumNames(SuggestionReviewService.Sort.values());

    private static final int DEFAULT_LIMIT = 20;
    private static final int DEFAULT_BATCH_LIMIT = 10;
    private static final int MAX_LIMIT = 100;

    private final SuggestionReviewService reviewService;
    private final SettingService settingService;
    private final UserNameService userNames;

    public ListSuggestionsHandler(SuggestionReviewService reviewService, SettingService settingService) {
        this(reviewService, settingService, null);
    }

    /** @param userNames null 이면 view batches 의 names 는 비어 있다 */
    public ListSuggestionsHandler(SuggestionReviewService reviewService, SettingService settingService,
                                  UserNameService userNames) {
        super(ListSuggestionsArgs.class);
        this.reviewService = reviewService;
        this.settingService = settingService;
        this.userNames = userNames;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.LIST_SUGGESTIONS.matches(toolName);
    }

    @Override
    public boolean concurrentSafe(String toolName) {
        return true;
    }

    @Override
    protected String handle(ToolState state, String toolName, ListSuggestionsArgs args) {
        ListSuggestionsArgs a = args == null
                ? new ListSuggestionsArgs(null, null, null, null, null, null, null, null, null, null, null, null) : args;
        Long universeId = UniverseScope.universeIdOf(state, settingService);
        if (universeId == null) {
            return UniverseScope.notConfigured(state);
        }
        // 화면의 요청과 같은 문 — 큐를 읽는 사람(Auditor 포함)만.
        if (!AuthContext.hasAnyRole(SuggestionReviewService.READERS)) {
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED,
                    "The Suggestion queue is read by a Semantic Layer role, Universe Admin, System Admin or Auditor");
        }
        try {
            String view = a.view() == null || a.view().isBlank() ? LIST : ReadToolResponse.oneOf("view", a.view(), VIEWS);
            ReadToolResponse.rejectUntaken(view, given(a), TAKES.get(view));
            return switch (view) {
                case BATCHES -> batches(universeId, a);
                case COUNTS -> counts(universeId, a);
                case ONE -> one(universeId, a);
                default -> list(universeId, a);
            };
        } catch (ReadToolResponse.Rejected e) {
            return e.response;
        } catch (BusinessException e) {
            HttpStatus status = e.getHttpStatus();
            if (status == null || status.is5xxServerError()) {
                throw e;
            }
            return ToolResponse.error(status == HttpStatus.FORBIDDEN || status == HttpStatus.UNAUTHORIZED
                    ? ToolResponse.NOT_AUTHORIZED : ToolResponse.INVALID_ARGUMENT, e.getMessage());
        }
    }

    private String list(Long universeId, ListSuggestionsArgs a) {
        int limit = limit(a, DEFAULT_LIMIT);
        int offset = offset(a);
        SuggestionReviewService.Sort sort = a.sort() == null ? SuggestionReviewService.Sort.SAME_TARGET
                : SuggestionReviewService.Sort.valueOf(ReadToolResponse.oneOf("sort", a.sort(), SORTS));
        SuggestionReviewService.Window window = reviewService.window(universeId, filter(a), grouping(a), sort, offset,
                limit);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("items", window.items());
        data.put("total", window.total());
        data.put("shownCount", window.items().size());
        data.put("truncated", offset + window.items().size() < window.total());
        return ToolResponse.success(data);
    }

    private String batches(Long universeId, ListSuggestionsArgs a) {
        int limit = limit(a, DEFAULT_BATCH_LIMIT);
        int offset = offset(a);
        SuggestionReviewService.BatchWindow window = reviewService.batchWindow(universeId, filter(a), offset, limit);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("batches", window.heads());
        data.put("total", window.total());
        data.put("shownCount", window.heads().size());
        data.put("truncated", offset + window.heads().size() < window.total());
        data.put("looseTotal", window.looseTotal());
        data.put("names", userNames == null ? Map.of()
                : userNames.namesOf(window.heads().stream().map(SuggestionBatchDto::userId).toList()));
        return ToolResponse.success(data);
    }

    private String counts(Long universeId, ListSuggestionsArgs a) {
        return ToolResponse.success(reviewService.counts(universeId, filter(a), grouping(a)));
    }

    private String one(Long universeId, ListSuggestionsArgs a) {
        ReadToolResponse.require(ONE, "id", a.id() == null || a.id().isBlank() ? null : a.id());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("items", List.of(reviewService.item(universeId, a.id().trim())));
        data.put("total", 1);
        data.put("shownCount", 1);
        data.put("truncated", false);
        return ToolResponse.success(data);
    }

    // 모르는 값은 서비스가 "거르지 않음" 으로 읽는다 — 틀린 값이 맞는 것 같은 결과로 돌아가지 않게 여기서 거절한다.
    private static SuggestionReviewService.Filter filter(ListSuggestionsArgs a) {
        String status = a.status() == null || a.status().isBlank() ? "PENDING"
                : ReadToolResponse.oneOf("status", a.status().trim().toUpperCase(Locale.ROOT), STATUSES);
        String kind = ReadToolResponse.oneOf("kind", a.kind(), KINDS);
        String action = ReadToolResponse.oneOf("action", a.action(), ACTIONS);
        String source = ReadToolResponse.oneOf("source", a.source(), SOURCES);
        return new SuggestionReviewService.Filter(Suggestion.Status.valueOf(status),
                kind == null ? null : Suggestion.Kind.valueOf(kind),
                action == null ? null : Suggestion.Action.valueOf(action),
                source == null ? null : Suggestion.Source.valueOf(source), a.q());
    }

    private static SuggestionReviewService.Grouping grouping(ListSuggestionsArgs a) {
        return new SuggestionReviewService.Grouping(a.batch() == null || a.batch().isBlank() ? null : a.batch().trim(),
                Boolean.TRUE.equals(a.loose()));
    }

    private static int limit(ListSuggestionsArgs a, int fallback) {
        return a.limit() == null ? fallback : Math.max(1, Math.min(a.limit(), MAX_LIMIT));
    }

    private static int offset(ListSuggestionsArgs a) {
        return a.offset() == null ? 0 : Math.max(0, a.offset());
    }

    private static Map<String, Object> given(ListSuggestionsArgs a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", a.status());
        m.put("kind", a.kind());
        m.put("action", a.action());
        m.put("source", a.source());
        m.put("q", a.q());
        m.put("sort", a.sort());
        m.put("batch", a.batch());
        m.put("loose", a.loose());
        m.put("limit", a.limit());
        m.put("offset", a.offset());
        m.put("id", a.id());
        return m;
    }

    private static List<String> enumNames(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).toList();
    }
}
