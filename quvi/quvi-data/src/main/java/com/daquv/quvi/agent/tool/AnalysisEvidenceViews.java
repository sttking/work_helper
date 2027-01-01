package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.agent.tool.CodeMappingReadHandler.dataOf;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.agent.tool.dto.AnalysisEvidenceViewArgs;
import com.daquv.quvi.agent.tool.settings.AnalysisEvidenceSettingArea;
import com.daquv.quvi.agent.tool.settings.SettingAction;
import com.daquv.quvi.agent.tool.settings.SettingField;
import com.daquv.quvi.controller.AnalysisEvidenceController;
import com.daquv.quvi.service.tool.ToolResponse;

/**
 * ListTables area analysisEvidence 의 view — Analysis Evidence 화면의 요청을 화면과 같은 컨트롤러로 읽는다. 어느 발화를 읽는지는 그
 * service 가 부른 사람의 Universe 와 역할로 정한다 — Universe 를 고르는 인자는 없다.
 */
public class AnalysisEvidenceViews implements SettingAreaPart {

    static final String SUMMARY = "summary";
    static final String RECORDS = "records";

    // 컨트롤러가 한 쪽을 이 크기로 자른다 — 넘는 값은 조용히 줄지 않고 거절한다.
    static final int MAX_SIZE = 200;
    static final int DEFAULT_SIZE = 50;

    private final AnalysisEvidenceController evidence;

    public AnalysisEvidenceViews(AnalysisEvidenceController evidence) {
        this.evidence = evidence;
    }

    @Override
    public String area() {
        return AnalysisEvidenceSettingArea.NAME;
    }

    @Override
    public List<SettingAction> views() {
        return List.of(
                new SettingAction(SUMMARY, "For one Semantic Table: how many answers had it as a candidate, looked it "
                        + "up, selected and used it, who asked, and the Expressions and Joins offered or used in the "
                        + "same answers (fragments). scanned and truncated say whether the count covers every answer "
                        + "in range.", List.of(SettingField.required("table", "string").note("a Semantic Table's "
                        + "name from ListTables"), SettingField.of("from", "string").note("first day, ISO date, "
                        + "inclusive"), SettingField.of("to", "string").note("last day, ISO date, inclusive"),
                        SettingField.of("askedBy", "string").note("only answers to this account's questions: part of "
                                + "the id, or the whole id with exactUser"),
                        SettingField.of("exactUser", "boolean").note("askedBy is the whole account id"),
                        SettingField.of("channel", "string").note("only answers asked on this channel"))),
                new SettingAction(RECORDS, "One Semantic Table's, Expression's or Join's records, one row per answer "
                        + "SQL that had it: the question, the stage it reached and the Workflow it belongs to "
                        + "(read it with GetWorkflowTrace). A page of at most " + MAX_SIZE + ", with totalElements.",
                        List.of(SettingField.required("kind", "string").oneOf(List.of("M", "E", "J"))
                                        .note("M a Semantic Table, E an Expression, J a Join"),
                                SettingField.required("key", "string").note("the Semantic Table's or Expression's name, "
                                        + "or the Join's condition as ListTables area semanticLayer view joins shows it"),
                                SettingField.of("stage", "string").note("only records of this stage, as a row's stage "
                                        + "shows it"),
                                SettingField.of("sort", "string").note("the list's sort, as a page's sort shows it"),
                                SettingField.of("page", "integer").note("zero-based; default 0"),
                                SettingField.of("size", "integer").note("rows per page, 1 to " + MAX_SIZE + "; default "
                                        + DEFAULT_SIZE),
                                SettingField.of("from", "string").note("first day, ISO date, inclusive"),
                                SettingField.of("to", "string").note("last day, ISO date, inclusive"),
                                SettingField.of("askedBy", "string").note("as in view summary"),
                                SettingField.of("exactUser", "boolean").note("as in view summary"),
                                SettingField.of("channel", "string").note("only answers asked on this channel"))));
    }

    @Override
    public String view(ToolState state, Long universeId, String view, Map<String, Object> filters,
                       Integer offset) {
        AnalysisEvidenceViewArgs a = ReadToolResponse.bind(filters, AnalysisEvidenceViewArgs.class);
        LocalDate from = date("from", a.from());
        LocalDate to = date("to", a.to());
        boolean exact = Boolean.TRUE.equals(a.exactUser());
        if (SUMMARY.equals(view)) {
            String table = ReadToolResponse.require(view, "table", blankToNull(a.table()));
            return ReadToolResponse.read(view, offset, () -> dataOf(evidence.summary(table, null, from, to,
                    blankToNull(a.askedBy()), exact, blankToNull(a.channel()))));
        }
        String kind = ReadToolResponse.oneOf("kind", ReadToolResponse.require(view, "kind", blankToNull(a.kind())),
                List.of("M", "E", "J"));
        String key = ReadToolResponse.require(view, "key", blankToNull(a.key()));
        int page = a.page() == null ? 0 : a.page();
        int size = a.size() == null ? DEFAULT_SIZE : a.size();
        if (page < 0 || size < 1 || size > MAX_SIZE) {
            throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT, "page is 0 or more and size is 1 to "
                    + MAX_SIZE);
        }
        return ReadToolResponse.read(view, offset, () -> dataOf(evidence.records(kind, key, null, from, to,
                blankToNull(a.askedBy()), exact, blankToNull(a.channel()), blankToNull(a.stage()),
                blankToNull(a.sort()), page, size)));
    }

    // 화면의 요청은 날짜가 아닌 글을 주소에서 거절한다 — 컨트롤러에 닿기 전에 고칠 모양과 함께 거절한다.
    private static LocalDate date(String field, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value.strip());
        } catch (DateTimeParseException e) {
            throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT, field + " `" + value
                    + "` is not an ISO date (yyyy-mm-dd)");
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
