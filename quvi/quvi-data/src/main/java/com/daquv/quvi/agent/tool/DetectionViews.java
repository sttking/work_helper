package com.daquv.quvi.agent.tool;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.ResponseEntity;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.DetectionViewArgs;
import com.daquv.quvi.agent.tool.settings.SettingAction;
import com.daquv.quvi.agent.tool.settings.SettingField;
import com.daquv.quvi.controller.DetectionController;
import com.daquv.quvi.dto.common.BaseResponse;
import com.daquv.quvi.entity.AnomalyRuleType;
import com.daquv.quvi.service.anomaly.DetectionService;
import com.daquv.quvi.util.ProductZone;

/**
 * ReadProspector area anomalyWatchRules 의 view — 대화하는 사람의 Universe 의 Detection 을 Prospector 화면과 같은 컨트롤러로 읽는다. 역할
 * 판정(Universe Admin 이상과 Auditor)이 컨트롤러에 있어 서비스를 부르면 그 판정을 건너뛴다.
 */
public class DetectionViews implements SettingAreaPart {

    static final String AREA = "anomalyWatchRules";
    static final String DETECTIONS = "detections";
    private static final String OPEN_COUNT = "openCount";
    private static final String COVERAGE = "coverage";
    // 컨트롤러는 모르는 갈래를 "거르지 않음" 으로 읽는다 — 틀린 값이 걸러진 것 같은 목록으로 돌아가지 않게 여기서 거절한다.
    private static final List<String> TYPES = Arrays.stream(AnomalyRuleType.values()).map(Enum::name).toList();
    // 한 행이 300여 자라 이만큼이면 대개 한 번에 잘리지 않고 온다.
    private static final int DEFAULT_SIZE = 30;

    private final DetectionController controller;

    public DetectionViews(DetectionController controller) {
        this.controller = controller;
    }

    @Override
    public String area() {
        return AREA;
    }

    @Override
    public List<SettingAction> views() {
        return List.of(
                new SettingAction(DETECTIONS, "This Universe's Anomaly Watch Detections — queries flagged as excessive, "
                        + "off-hours, repeated or harvesting-like, why, and whether someone reviewed them — that "
                        + "occurred from from to to (at most " + DetectionService.MAX_RANGE_DAYS + " days apart), newest "
                        + "first: summary (detected — false positives left out —, open, falsePositive, totalQueries: "
                        + "people's queries in the range, targetUsers) and detectionTotal over the whole range, then at "
                        + "most size rows; one read holds at most the newest " + DetectionService.MAX_DETECTION_ROWS
                        + ", and when fewer than detectionTotal are listed, more says how to see the rest. A row: id "
                        + "(what op review takes), occurredAt, userId, type, reason, severity, status (OPEN: nobody "
                        + "reviewed it yet; CONFIRMED; FALSE_POSITIVE: an ordinary query), reviewedBy and reviewedAt, "
                        + "workflowId and sessionId of the turn when known, detectedBy (RULE: the rule check counting "
                        + "queries; REVIEW: Prospector reading the turn) and reasonCode. Reading a Detection is not "
                        + "reviewing it. A Detection holds counts, hours, thresholds and reason codes only, never the "
                        + "question or its results; what was asked is in its turn (GetWorkflowTrace with its "
                        + "workflowId, under that tool's own permissions).",
                        List.of(SettingField.of("from", "string").note("First day of occurrence to include (YYYY-MM-DD). "
                                        + "Omitted: 6 days before to"),
                                SettingField.of("to", "string").note("Last day of occurrence to include (YYYY-MM-DD). "
                                        + "Omitted: today"),
                                SettingField.of("user", "string").note("Only this person's Detections: a userId as rows "
                                        + "show it, matched exactly"),
                                SettingField.of("type", "string").oneOf(TYPES).note("EXCESSIVE: too many queries in a "
                                        + "day. OFF_HOURS: queries in the off-hours window. REPEAT: the same question "
                                        + "many times in a day. PATTERN: many different tables in a short window, or "
                                        + "Prospector reading a turn as data harvesting"),
                                SettingField.of("size", "integer").note("Default " + DEFAULT_SIZE + ", 1 to "
                                        + DetectionService.MAX_DETECTION_ROWS))),
                new SettingAction(OPEN_COUNT, "enabled (whether Anomaly Watch is on in this Universe) and open: OPEN "
                        + "Detections this person can review, those on their own queries left out; 0 while Anomaly "
                        + "Watch is off.", List.of()),
                new SettingAction(COVERAGE, "Prospector's Detection reading over the last 24 hours: watchOn, reviewOn "
                        + "(Detection reading on), turns (people's turns that ended), read, failed, skipped, waiting "
                        + "(due but not read yet), reported (Detections it raised), capped (only part was counted); read "
                        + "it before saying a quiet day had no Detections, since a turn not read raises none.",
                        List.of()));
    }

    @Override
    public String view(ToolState state, Long universeId, String view, Map<String, Object> filters,
                       Integer offset) {
        DetectionViewArgs a = ReadToolResponse.bind(filters, DetectionViewArgs.class);
        return switch (view) {
            case OPEN_COUNT -> ReadToolResponse.read(view, offset, () -> dataOf(controller.openCount()));
            case COVERAGE -> ReadToolResponse.read(view, offset, () -> dataOf(controller.coverage()));
            default -> list(a, offset);
        };
    }

    private String list(DetectionViewArgs a, Integer offset) {
        int size = a.size() == null ? DEFAULT_SIZE : a.size();
        if (size < 1 || size > DetectionService.MAX_DETECTION_ROWS) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "size is 1 to " + DetectionService.MAX_DETECTION_ROWS + "; got " + size);
        }
        LocalDate from = date("from", a.from());
        LocalDate to = date("to", a.to());
        // 서비스와 같은 기본 구간으로 미리 잰다 — 넘는 구간은 서비스가 거절하는데, 그 사유를 이 도구의 말로 돌려주려는 것이다.
        LocalDate end = to != null ? to : LocalDate.now(ProductZone.ZONE);
        LocalDate start = from != null ? from : end.minusDays(6);
        if (start.isAfter(end)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "from " + start + " is after to " + end);
        }
        if (start.plusDays(DetectionService.MAX_RANGE_DAYS).isBefore(end)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "from and to span at most "
                    + DetectionService.MAX_RANGE_DAYS + " days; got " + start + " to " + end);
        }
        String type = ReadToolResponse.oneOf("type", a.type(), TYPES);
        String user = a.user() == null || a.user().isBlank() ? null : a.user().strip();
        return ReadToolResponse.read(DETECTIONS, offset, () -> {
            DetectionService.Dashboard d = dataOf(controller.dashboard(from, to, user, type));
            List<DetectionService.DetectionRow> rows = d.detections();
            List<DetectionService.DetectionRow> shown = rows.size() > size ? rows.subList(0, size) : rows;
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("from", start);
            body.put("to", end);
            body.put("summary", d.summary());
            body.put("detectionTotal", d.detectionTotal());
            body.put("shown", shown.size());
            if (shown.size() < d.detectionTotal()) {
                body.put("more", "Only the newest " + shown.size() + " of " + d.detectionTotal() + " Detections are "
                        + "listed. " + (shown.size() < rows.size() ? "Raise size, or narrow" : "Narrow")
                        + " from and to, user or type to see the older ones.");
            }
            body.put("detections", shown);
            return body;
        });
    }

    private static LocalDate date(String field, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value.strip());
        } catch (DateTimeParseException e) {
            throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT,
                    field + " `" + value + "` is not a date (YYYY-MM-DD)");
        }
    }

    private static <T> T dataOf(ResponseEntity<? extends BaseResponse<T>> response) {
        return response.getBody() == null ? null : response.getBody().getData();
    }
}
