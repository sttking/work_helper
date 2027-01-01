package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.controller.AnalysisEvidenceController;
import com.daquv.quvi.dto.common.BaseResponse;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.nl2sql.QuestionShape;
import org.springframework.http.ResponseEntity;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;

/**
 * ListWorkflows 의 view statistics — Trace 의 Statistics 를 화면과 같은 컨트롤러로 읽는다. 범위·역할 판정은 그 아래 service 가
 * Trace 의 판정({@code TraceReadService#readScope})으로 하고, 이 스레드에는 시킨 사람의 신원이 실려 있다. Universe 는 그 사람이
 * 선 곳이라 인자로 고르지 않는다.
 */
public class WorkflowStatistics {

    static final String VIEW = "statistics";

    // 화면의 channel 선택지와 같은 값 — 모르는 값은 진입 유형으로 읽혀 조용히 0 건이 되므로 여기서 거절한다.
    static final List<String> CHANNELS = List.of("QUESTIONS", "CHAT", "NL2SQL", "MCP", "QUVI_BOT", "TRIGGER",
            "BOT_TRIGGER", "EVAL", "BOT_TEST");
    private static final List<String> TYPES = Arrays.stream(QuestionShape.Type.values()).map(Enum::name).toList();

    private final AnalysisEvidenceController evidence;
    private final SettingService settingService;

    public WorkflowStatistics(AnalysisEvidenceController evidence, SettingService settingService) {
        this.evidence = evidence;
        this.settingService = settingService;
    }

    /**
     * 받지 않는 칸은 부르는 쪽이 거절한다.
     *
     * @param startFrom {@code yyyy-MM-dd}, 이 날부터(포함). {@code startTo} 는 이 날까지(포함)
     */
    String read(ToolState state, String startFrom, String startTo, String userId, String channel,
                String type, Boolean excludeStarter, Integer offset) {
        // 범위가 없는 사람에게 service 는 빈 집계를 준다 — "아무도 묻지 않았다" 와 갈리지 않으니 먼저 끊는다.
        if (UniverseScope.universeIdOf(state, settingService) == null) {
            return UniverseScope.notConfigured(state);
        }
        try {
            LocalDate from = date("startFrom", startFrom);
            LocalDate to = date("startTo", startTo);
            if (from != null && to != null && from.isAfter(to)) {
                throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT,
                        "startFrom " + from + " is after startTo " + to);
            }
            String user = blankToNull(userId);
            String ch = ReadToolResponse.oneOf("channel", blankToNull(channel), CHANNELS);
            String t = ReadToolResponse.oneOf("type", blankToNull(type), TYPES);
            boolean noStarter = Boolean.TRUE.equals(excludeStarter);
            return ReadToolResponse.read(VIEW, offset, () -> {
                ResponseEntity<? extends BaseResponse<?>> response =
                        evidence.overview(null, from, to, user, ch, t, noStarter);
                return response.getBody() == null ? null : response.getBody().getData();
            });
        } catch (ReadToolResponse.Rejected e) {
            return e.response;
        }
    }

    private static LocalDate date(String field, String raw) {
        String value = blankToNull(raw);
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT,
                    field + " `" + value + "` is not a date in the form 2026-09-15");
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
