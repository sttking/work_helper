package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.agent.tool.CodeMappingReadHandler.dataOf;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.agent.tool.dto.ListDecodingRulesArgs;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.ColumnProfileController;
import com.daquv.quvi.controller.DecodingRuleController;
import com.daquv.quvi.dto.decoding.DecodingRuleTargetDto;
import com.daquv.quvi.service.tool.ToolResponse;

/**
 * ListDecodingRules 의 화면 view — Agent 화면의 Decoding Rule 판과 Column Profile 이 읽는 행을 화면과 같은 컨트롤러로, 대화의 Version
 * 에서 그대로 돌려준다. view rules·columnProfileValues 는 agent 가 읽는 모양(column 이름으로 짚고 id 가 없다)이라 화면이 고치고
 * 그리는 칸을 싣지 않는다. 수집한 값과 저장하지 않은 규칙의 column 은 Semantic Layer 화면과 같은 사람만 읽는다 — Auditor 는 아니다.
 */
final class DecodingRuleScreenViews {

    static final String RULE_ROWS = "ruleRows";
    static final String CANDIDATE_COLUMNS = "candidateColumns";
    static final String PROFILES = "profiles";
    static final String PROFILE_VALUE_PAGE = "profileValuePage";
    static final String DRAFT_PROFILE = "draftProfile";

    /** view → 받는 인자. 순서가 거절 문구의 view 목록 순서다. */
    static final Map<String, Set<String>> TAKES = new LinkedHashMap<>();

    static {
        TAKES.put(RULE_ROWS, Set.of("offset"));
        TAKES.put(CANDIDATE_COLUMNS, Set.of("offset"));
        TAKES.put(PROFILES, Set.of("offset"));
        TAKES.put(PROFILE_VALUE_PAGE, Set.of("profileId", "query", "page", "limit", "offset"));
        TAKES.put(DRAFT_PROFILE, Set.of("target", "ruleId", "offset"));
    }

    // 화면의 값 page 의 기본 — 화면의 요청이 page·size 를 싣지 않으면 컨트롤러가 이 값을 쓴다.
    static final int DEFAULT_SIZE = 100;

    private final DecodingRuleController rules;
    private final ColumnProfileController profiles;

    DecodingRuleScreenViews(DecodingRuleController rules, ColumnProfileController profiles) {
        this.rules = rules;
        this.profiles = profiles;
    }

    static boolean isView(String view) {
        return TAKES.containsKey(view);
    }

    String read(ToolState state, String view, ListDecodingRulesArgs args) {
        Set<QuviRole> held = QuviRole.expand(AuthContext.getCurrentRoles());
        boolean values = PROFILE_VALUE_PAGE.equals(view) || DRAFT_PROFILE.equals(view);
        Set<QuviRole> readers = values ? QuviRole.CURATORS : QuviRole.CURATION_READERS;
        if (held.stream().noneMatch(readers::contains)) {
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, values
                    ? "A Column Profile's values and an unsaved rule's column are read by the people who work on the "
                    + "Decoding Rule screen (" + QuviRole.labelsOf(QuviRole.CURATORS) + "); view profiles shows each "
                    + "profile's collection state."
                    : "Decoding Rules are read by the people who open the Agent screen ("
                    + QuviRole.labelsOf(QuviRole.CURATION_READERS) + ").");
        }
        Long versionId = state.getVersionId();
        Integer offset = args.offset();
        try {
            ReadToolResponse.rejectUntaken(view, given(args), TAKES.get(view));
            return switch (view) {
                case RULE_ROWS -> ReadToolResponse.read(view, offset, () -> dataOf(rules.list(null, versionId)));
                case CANDIDATE_COLUMNS -> ReadToolResponse.read(view, offset,
                        () -> dataOf(rules.candidateColumns(versionId)));
                case PROFILES -> ReadToolResponse.read(view, offset, () -> dataOf(profiles.list(null, versionId)));
                case PROFILE_VALUE_PAGE -> {
                    Long profileId = ReadToolResponse.require(view, "profileId", args.profileId());
                    int page = args.page() == null ? 0 : args.page();
                    int size = args.limit() == null ? DEFAULT_SIZE : args.limit();
                    yield ReadToolResponse.read(view, offset, () -> dataOf(profiles.values(profileId,
                            blankToNull(args.query()), page, size)));
                }
                default -> {
                    DecodingRuleTargetDto t = ReadToolResponse.require(view, "target", args.target());
                    Long sourceId = ReadToolResponse.require(view, "target.universeSourceId", t.universeSourceId());
                    String table = ReadToolResponse.require(view, "target.tableName", blankToNull(t.tableName()));
                    String column = ReadToolResponse.require(view, "target.columnName", blankToNull(t.columnName()));
                    yield ReadToolResponse.read(view, offset, () -> dataOf(profiles.draft(versionId, args.ruleId(),
                            sourceId, blankToNull(t.dbName()), blankToNull(t.schemaName()), table, column)));
                }
            };
        } catch (ReadToolResponse.Rejected r) {
            return r.response;
        }
    }

    /** 화면 view 가 아닌 view(rules·columnProfileValues)에 화면 view 의 인자가 실렸는가 — 실렸으면 그 이름들. */
    static List<String> screenOnlyGiven(ListDecodingRulesArgs args) {
        return given(args).entrySet().stream()
                .filter(e -> e.getValue() != null && List.of("offset", "profileId", "ruleId", "target")
                        .contains(e.getKey()))
                .map(Map.Entry::getKey).toList();
    }

    private static Map<String, Object> given(ListDecodingRulesArgs a) {
        Map<String, Object> given = new LinkedHashMap<>();
        given.put("column", a.column());
        given.put("query", a.query());
        given.put("page", a.page());
        given.put("limit", a.limit());
        given.put("offset", a.offset());
        given.put("profileId", a.profileId());
        given.put("ruleId", a.ruleId());
        given.put("target", a.target());
        return given;
    }

    // 화면은 빈 칸을 주소에 싣지 않는다 — 빈 글을 거르기로 넘기면 아무것도 맞지 않는다.
    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
