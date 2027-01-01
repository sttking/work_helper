package com.daquv.quvi.dto.prospector;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import com.daquv.quvi.dto.suggestion.Suggestion;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Prospector 설정의 세 모양 — Universe 기본값, Universe Admin 이 자기 turn 에 채운 항목, 그 둘을 겹친 값.
 * 앞의 둘은 각자 행의 JSON 한 칸이다.
 */
public final class ProspectorSettings {

    private ProspectorSettings() {}

    /** 읽을 turn 의 범위. {@code ALL} 은 홀로 서고, 나머지는 섞어 고른다. */
    public enum ReadScope { ALL, SIGNALLED, EDITED, VOC }

    /** {@code AT_TIME} 은 정한 시각(KST)에 그때까지 범위에 든 turn 을, {@code ON_ENTRY} 는 범위에 드는 대로 읽는다. */
    public enum Mode { AT_TIME, ON_ENTRY }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Schedule(Mode mode, String at) {

        public static final Schedule NIGHTLY = new Schedule(Mode.AT_TIME, "02:00");

        /** {@code AT_TIME} 의 시각. 모양이 틀리면 null. */
        public LocalTime time() {
            if (at == null) return null;
            try {
                return LocalTime.parse(at.trim());
            } catch (RuntimeException e) {
                return null;
            }
        }
    }

    /**
     * Universe 기본값. {@code modelName} 이 비면 Prospector node 의 모델(그것도 없으면 Universe 의 모델)이고,
     * {@code modelChoices} 는 Universe Admin 이 자기 turn 에 고를 수 있게 연 모델 이름이다.
     *
     * @param enabledAt 마지막으로 켠 시각 — 그 전에 끝난 turn 은 읽지 않는다
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UniverseDefault(
            boolean enabled,
            Set<ReadScope> scope,
            Schedule schedule,
            String modelName,
            List<String> modelChoices,
            Set<Suggestion.Kind> kinds,
            LocalDateTime enabledAt) {

        /** 칸이 없을 때 — 꺼져 있다. 켜면 신호와 VOC 가 남은 turn 을 밤에 읽는다. */
        // 이 Set 들은 빈 칸을 채우며 모든 Universe 의 설정에 그대로 실려 나가므로 바꿀 수 없게 감싼다 — 한 곳이 고치면 재기동까지
        // 모든 Universe 의 기본값이 바뀐다. Set.copyOf 는 순서를 흩어 화면·JSON 의 항목 순서가 흔들리므로 EnumSet 을 감싼다.
        public static final UniverseDefault OFF = new UniverseDefault(false,
                Collections.unmodifiableSet(EnumSet.of(ReadScope.SIGNALLED, ReadScope.VOC)), Schedule.NIGHTLY, null,
                List.of(), Collections.unmodifiableSet(EnumSet.allOf(Suggestion.Kind.class)), null);
    }

    /** Universe Admin 이 자기 turn 에 채운 항목 — 채운 것만 기본값을 덮는다. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Overlay(
            Boolean off,
            Set<ReadScope> scope,
            Schedule schedule,
            String modelName,
            Set<Suggestion.Kind> kinds) {

        public static final Overlay EMPTY = new Overlay(null, null, null, null, null);

        public boolean isEmpty() {
            return off == null && scope == null && schedule == null && modelName == null && kinds == null;
        }
    }

    /** 설정 화면 한 벌. {@code resolved} 는 지금 부르는 사람의 turn 에 걸리는 값이다. */
    public record View(UniverseDefault universeDefault, Overlay overlay, Resolved resolved) {}

    /**
     * 한 사람의 turn 에 실제로 걸리는 값.
     *
     * @param modelName null 이면 Prospector node 의 모델
     */
    public record Resolved(boolean on, Set<ReadScope> scope, Schedule schedule, String modelName,
                           Set<Suggestion.Kind> kinds) {

        public static Resolved off() {
            return new Resolved(false, Set.of(), null, null, Set.of());
        }
    }
}
