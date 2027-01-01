package com.daquv.quvi.dto.mcpevent;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * MCP Event 의 event 조건 하나의 정의 — 승인된 것이 {@code events/list} 의 event 하나다. 저장은 {@link McpEventEntry} 가 들고(요청·승인
 * 이력과 함께), 확인·목록은 승인된 정의에 그 조건의 id·이름·켬/끔을 얹은 이 모양을 읽는다.
 *
 * <p>조건은 SQL 과 그 SQL 이 도는 DB Source 자리만 정한다 — 누구의 신원으로 도는지는 구독이 정한다.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class McpEventCondition {

    private String id;

    /** event name — 저장 뒤 바뀌지 않는다. 구독이 이 이름으로 걸려 있다. */
    private String name;

    private String description;

    /** SELECT 하나. 행이 하나라도 나오면 맞은 것이다. {@code :이름} 자리는 구독 인자가 채운다. */
    private String sql;

    /** SQL 이 도는 그 Universe 의 DB Source 자리(binding) — 요청할 때 정한다. 기본은 그 Universe 의 기본 자리다. */
    private Long universeSourceId;

    private List<Parameter> parameters = new ArrayList<>();

    /** 둘 중 하나만 있다 — 분 주기 또는 Spring 6-field cron. 실제 확인은 tick 간격(기본 1분)보다 촘촘하지 않다. */
    private Integer everyMinutes;
    private String cron;

    private Notify notifyOn;

    /** {@link Notify#NEW_ROWS} 의 행 구분 칸 — 결과 열 이름. */
    private String keyColumn;

    private Payload payload;

    private boolean enabled;

    private String updatedBy;

    private Instant updatedAt;

    public enum Notify {
        /** 안 맞다가 맞게 되면 한 번. */
        BECOMES_MET,
        /** 키 칸의 값을 처음 보는 행이 있을 때마다. */
        NEW_ROWS
    }

    public enum Payload { COUNT, ROWS }

    public enum ParameterType { NUMBER, TEXT, DATE }

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Parameter {
        private String name;
        private ParameterType type;
        private String description;
        /** 비면 구독할 때 꼭 채워야 한다. */
        private String defaultValue;
    }
}
