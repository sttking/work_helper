package com.daquv.quvi.agent.tool;

import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CardSpeech;
import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.agent.tool.dto.DetectionReviewArgs;
import com.daquv.quvi.agent.tool.dto.EditSettingAreasArgs;
import com.daquv.quvi.agent.tool.settings.SettingAction;
import com.daquv.quvi.agent.tool.settings.SettingField;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.controller.DetectionController;
import com.daquv.quvi.dto.common.BaseResponse;
import com.daquv.quvi.entity.DetectionStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.anomaly.DetectionService;
import com.daquv.quvi.service.anomaly.DetectionService.DetectionRow;

/**
 * EditProspector area anomalyWatchRules op review — Detection 을 확인·오탐·OPEN 으로 바꾸는 확인 카드. 첫 호출은 아무것도 쓰지 않고, 화면이
 * 거절할 것(자기 조회에 걸린 Detection)을 미리 거절한 뒤 카드만 세운다. 카드를 누른 사람의 호출이 Prospector 화면과 같은 컨트롤러로
 * 쓰고, 역할과 자기 Detection 거절은 그 아래에서 누른 사람으로 다시 잰다.
 */
public class DetectionReview implements SettingAreaPart {

    static final String REVIEW = "review";
    private static final List<String> STATUSES = Arrays.stream(DetectionStatus.values()).map(Enum::name).toList();
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final DetectionController controller;
    private final DetectionService detections;

    public DetectionReview(DetectionController controller, DetectionService detections) {
        this.controller = controller;
        this.detections = detections;
    }

    @Override
    public String area() {
        return DetectionViews.AREA;
    }

    @Override
    public List<SettingAction> buttons() {
        return List.of(new SettingAction(REVIEW, "Set one Detection's status — CONFIRMED (the operator looked and it is "
                + "a real concern), FALSE_POSITIVE (an ordinary query) or back to OPEN. Whoever presses becomes its "
                + "reviewer, and OPEN clears the reviewer; the Detection itself is never deleted. Raise it only when the "
                + "operator has said which Detection and which status — do not judge a Detection yourself — and read it "
                + "first with view detections. Rejected: a Detection on this person's own queries (another Universe "
                + "Admin reviews it); one that already has that status; an id not in this Universe.",
                List.of(SettingField.required("id", "string").note("id of a Detection from view detections"),
                        SettingField.required("status", "string").oneOf(STATUSES),
                        SettingField.of("said", "string").note("The operator's words this rests on, copied verbatim "
                                + "from the conversation; shown on the card, not kept on the Detection"))));
    }

    @Override
    public String press(ToolState state, String toolName, EditSettingAreasArgs args, Long universeId) {
        DetectionReviewArgs values = ReadToolResponse.bind(args.values(), DetectionReviewArgs.class);
        Long id;
        try {
            id = args.id() == null || args.id().isBlank() ? null : Long.valueOf(args.id().strip());
        } catch (NumberFormatException e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "id `" + args.id() + "` is not a Detection id — "
                    + "ids from ReadProspector area " + area() + ", view " + DetectionViews.DETECTIONS);
        }
        if (id == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "id is required — a Detection id from "
                    + "ReadProspector area " + area() + ", view " + DetectionViews.DETECTIONS);
        }
        if (values.status() == null || values.status().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "values.status is required — one of " + STATUSES);
        }
        String wanted = values.status().strip().toUpperCase(Locale.ROOT);
        if (!STATUSES.contains(wanted)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "status `" + values.status() + "` is not one of "
                    + STATUSES);
        }
        DetectionStatus status = DetectionStatus.valueOf(wanted);
        if (state.confirms(args.confirm())) {
            DetectionRow row = dataOf(controller.review(id, Map.of("status", status.name())));
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("message", "Detection " + id + " is now " + status + ".");
            data.put("detection", row);
            return ToolResponse.success(data);
        }
        String me = AuthContext.getCurrentUserId();
        DetectionRow row;
        try {
            row = detections.detection(me, id);
        } catch (BusinessException e) {
            if (e.getHttpStatus() != HttpStatus.NOT_FOUND) {
                throw e;
            }
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "No Detection has id " + id + " in this "
                    + "Universe — ids from ReadProspector area " + area() + ", view " + DetectionViews.DETECTIONS);
        }
        // 누를 때 서비스가 다시 거절한다 — 여기서는 누를 수 없는 카드를 세우지 않을 뿐이다.
        if (me.equals(row.userId())) {
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, "Detection " + row.id() + " was raised on this "
                    + "person's own queries, so they cannot review it; another Universe Admin does. Nothing was changed.");
        }
        if (row.status() == status) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT, "Detection " + row.id() + " is already " + status + ".");
        }
        CardSpeech speech = CardSpeech.of(Said.of("lead.detection." + status, "id", row.id()),
                Said.of("effect.detection." + status));
        Map<String, Object> card = new LinkedHashMap<>();
        card.put("status", status.name());
        if (values.said() != null && !values.said().isBlank()) {
            card.put("said", values.said());
        }
        return ToolResponse.success(ConfirmRequiredData.forDetection("Detection " + row.id(),
                List.of(ConfirmRequiredData.Change.named(raw(row), label(row),
                        CardValue.code("detectionStatus", row.status()),
                        CardValue.code("detectionStatus", status))), speech, state, toolName,
                new EditSettingAreasArgs(null, area(), REVIEW, String.valueOf(id), card, null)));
    }

    // 카드는 상태 한 줄이라, 누르는 사람이 어느 Detection 인지 알아볼 것을 그 줄의 머리에 싣는다.
    private static Said label(DetectionRow row) {
        List<Said> parts = parts(row).map(CardValue::said).toList();
        return language -> parts.stream().map(p -> p.in(language)).collect(Collectors.joining(" · "));
    }

    private static String raw(DetectionRow row) {
        return parts(row).map(CardValue::raw).collect(Collectors.joining(" · "));
    }

    private static Stream<CardValue> parts(DetectionRow row) {
        return Stream.of(CardValue.of("#" + row.id()),
                        CardValue.of(row.occurredAt() == null ? null : row.occurredAt().format(WHEN)),
                        CardValue.of(row.userId()), CardValue.code("detectionType", row.type()),
                        CardValue.code("detectionSeverity", row.severity()), CardValue.of(row.reason()))
                .filter(v -> v.raw() != null && !v.raw().isBlank());
    }

    private static <T> T dataOf(ResponseEntity<? extends BaseResponse<T>> response) {
        return response.getBody() == null ? null : response.getBody().getData();
    }
}
