package com.daquv.quvi.agent.tool;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.agent.tool.dto.ReadInquiryPurposesArgs;
import com.daquv.quvi.controller.InquiryPurposeController;
import com.daquv.quvi.dto.common.BaseResponse;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeChoiceDto;
import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.util.Strings;
import org.springframework.http.ResponseEntity;

/**
 * ReadInquiryPurposes — 조회 목적의 기록을 그 기록을 읽던 화면과 같은 컨트롤러로 읽는다. 누가 읽는지(Universe 를 운영하는 사람·Auditor)와
 * 어느 Universe 의 기록인지(부른 사람이 선 Universe)는 컨트롤러가 이 스레드에 실린 신원으로 정한다. 인자로 Universe 를 고르지 않는다.
 */
public class ReadInquiryPurposesHandler extends AbstractToolHandler<ToolState, ReadInquiryPurposesArgs> {

    static final String CHOICES = "choices";
    static final String INQUIRIES = "inquiries";
    static final String UNDECLARED = "undeclared";
    private static final List<String> VIEWS = List.of(CHOICES, INQUIRIES, UNDECLARED);
    private static final Map<String, Set<String>> TAKES = Map.of(
            CHOICES, Set.of("from", "to", "userId", "code", "page", "size", "offset"),
            INQUIRIES, Set.of("choiceIds", "offset"),
            UNDECLARED, Set.of("from", "to", "userId", "page", "size", "offset"));
    static final int DEFAULT_SIZE = 50;
    static final int MAX_SIZE = 200;
    // 한 번에 여는 고른 기록 — 그 아래 질문이 다 실리므로 화면의 요청(500)보다 좁힌다.
    static final int MAX_CHOICES = 50;

    private final InquiryPurposeController record;

    /** record 가 null 이면 NOT_CONFIGURED 로 답한다. */
    public ReadInquiryPurposesHandler(InquiryPurposeController record) {
        super(ReadInquiryPurposesArgs.class);
        this.record = record;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.READ_INQUIRY_PURPOSES.matches(toolName);
    }

    @Override
    public boolean concurrentSafe(String toolName) {
        return true;
    }

    @Override
    protected String handle(ToolState state, String toolName, ReadInquiryPurposesArgs args) {
        if (record == null) {
            return ToolResponse.error(ToolResponse.NOT_CONFIGURED, "the inquiry purpose record cannot be read here");
        }
        ReadInquiryPurposesArgs a = args == null
                ? new ReadInquiryPurposesArgs(null, null, null, null, null, null, null, null, null) : args;
        try {
            String view = Strings.stripToNull(a.view()) == null ? CHOICES
                    : ReadToolResponse.oneOf("view", a.view(), VIEWS);
            ReadToolResponse.rejectUntaken(view, given(a), TAKES.get(view));
            if (INQUIRIES.equals(view)) {
                String ids = choiceIds(a.choiceIds());
                return ReadToolResponse.read(view, a.offset(), () -> {
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("questions", dataOf(record.questions(ids)));
                    out.put("otherInquiries", dataOf(record.inquiries(ids)));
                    return out;
                });
            }
            LocalDate from = date("from", a.from());
            LocalDate to = date("to", a.to());
            String userId = Strings.stripToNull(a.userId());
            int page = a.page() == null ? 0 : a.page();
            if (page < 0) {
                throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT, "page starts at 0; got " + page);
            }
            int size = a.size() == null ? DEFAULT_SIZE : a.size();
            if (size < 1 || size > MAX_SIZE) {
                throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT, "size is 1 to " + MAX_SIZE + "; got "
                        + size);
            }
            if (UNDECLARED.equals(view)) {
                return ReadToolResponse.read(view, a.offset(),
                        () -> dataOf(record.undeclaredRecord(from, to, userId, page, size)));
            }
            String code = Strings.stripToNull(a.code());
            return ReadToolResponse.read(view, a.offset(),
                    () -> choices(dataOf(record.choices(from, to, userId, code, page, size))));
        } catch (ReadToolResponse.Rejected e) {
            return e.response;
        }
    }

    // 고른 직후·선언 직후의 응답에만 차는 칸은 기록 읽기에 늘 비어 있다 — 줄마다 null 셋이 문맥을 먹지 않게 뺀다.
    private static Map<String, Object> choices(Map<String, Object> page) {
        if (page == null || !(page.get("content") instanceof List<?> rows)) {
            return page;
        }
        List<Object> content = new ArrayList<>(rows.size());
        for (Object row : rows) {
            if (!(row instanceof InquiryPurposeChoiceDto c)) {
                content.add(row);
                continue;
            }
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("id", c.id());
            line.put("userId", c.userId());
            line.put("code", c.code());
            line.put("name", c.name());
            line.put("reason", c.reason());
            line.put("channel", c.channel());
            line.put("clientIp", c.clientIp());
            line.put("chosenAt", c.chosenAt());
            line.put("questionCount", c.questionCount());
            line.put("lastQuestionAt", c.lastQuestionAt());
            content.add(line);
        }
        Map<String, Object> out = new LinkedHashMap<>(page);
        out.put("content", content);
        return out;
    }

    private static Map<String, Object> given(ReadInquiryPurposesArgs a) {
        Map<String, Object> m = new HashMap<>();
        m.put("from", a.from());
        m.put("to", a.to());
        m.put("userId", a.userId());
        m.put("code", a.code());
        m.put("choiceIds", a.choiceIds());
        m.put("page", a.page());
        m.put("size", a.size());
        m.put("offset", a.offset());
        return m;
    }

    // 컨트롤러는 숫자가 아닌 id 를 한국어 문장으로 거절하고 500 개 뒤를 말없이 버린다 — 여기서 먼저 영어로 거절한다.
    private static String choiceIds(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            throw new ReadToolResponse.Rejected(ToolResponse.MISSING_ARGUMENT, "view inquiries takes choiceIds: ids "
                    + "from view choices");
        }
        if (raw.size() > MAX_CHOICES) {
            throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT, "at most " + MAX_CHOICES + " choiceIds "
                    + "at a time; got " + raw.size());
        }
        List<String> ids = new ArrayList<>(raw.size());
        for (String id : raw) {
            String value = id == null ? "" : id.strip();
            if (!value.matches("\\d{1,18}")) {
                throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT, "choiceIds `" + id + "` is not an "
                        + "id from view choices");
            }
            ids.add(value);
        }
        return String.join(",", ids);
    }

    private static LocalDate date(String field, String raw) {
        String value = Strings.stripToNull(raw);
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT,
                    field + " `" + value + "` is not a date like 2026-12-16");
        }
    }

    private static <T> T dataOf(ResponseEntity<? extends BaseResponse<T>> response) {
        return response.getBody() == null ? null : response.getBody().getData();
    }
}
