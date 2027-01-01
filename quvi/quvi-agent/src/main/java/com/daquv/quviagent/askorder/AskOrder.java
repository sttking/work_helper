package com.daquv.quviagent.askorder;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 저장된 Ask Order 하나.
 *
 * @param revision  읽은 때의 번호 — 바꿀 때 그대로여야 한다
 * @param updatedAt UTC 벽시계
 */
public record AskOrder(Long id, long revision, Definition definition, String updatedBy, LocalDateTime updatedAt) {

    /**
     * 사람이 정하는 것 전부.
     *
     * @param universeId   이 Universe 의 대화만 쓴다. 없으면 null
     * @param everyoneAsks 누구의 에이전트든 물을 수 있는가. 정하지 않았으면 null 이고 저장되지 않는다
     * @param askerGroupId {@code everyoneAsks} 가 false 일 때 물을 수 있는 Group
     * @param workHours    근무 시간만 세는 단계가 없으면 null 이어도 된다
     * @param tools        결정을 물을 수 있는 도구 — 비면 질문만 한다
     * @param openLimit    아직 물을 사람이 남은 Ask 가 한때에 많아야 몇 개인가. 없으면 null
     * @param dayLimit     한 사람에게 24시간에 많아야 몇 번 묻는가. 없으면 null
     */
    public record Definition(String name, String description, Long universeId, Boolean everyoneAsks, Long askerGroupId,
                             WorkHours workHours, List<Step> steps, List<Tool> tools, Integer openLimit,
                             Integer dayLimit) {

        public Definition {
            steps = steps == null ? List.of() : List.copyOf(steps);
            tools = tools == null ? List.of() : List.copyOf(tools);
        }

        public Definition(String name, String description, Long universeId, Boolean everyoneAsks, Long askerGroupId,
                          WorkHours workHours, List<Step> steps, List<Tool> tools) {
            this(name, description, universeId, everyoneAsks, askerGroupId, workHours, steps, tools, null, null);
        }

        public Definition(String name, String description, Long universeId, Boolean everyoneAsks, Long askerGroupId,
                          WorkHours workHours, List<Step> steps) {
            this(name, description, universeId, everyoneAsks, askerGroupId, workHours, steps, List.of());
        }
    }

    /**
     * 한 차례에 함께 묻는 사람 — 이름을 올린 사람이거나 Group 하나다. {@code waitMinutes} 와 {@code counts} 는 정하지 않았으면 null 이고
     * 저장되지 않는다.
     */
    public record Step(List<String> people, Long groupId, Integer waitMinutes, WaitCounts counts) {

        public Step {
            people = people == null ? List.of() : List.copyOf(people);
        }
    }

    /**
     * @param server 등록된 MCP Server 의 이름
     * @param tool   그 서버가 붙인 이름 — 여러 서버가 같은 이름을 내어 대화에서 달리 보여도 이것이다
     */
    public record Tool(String server, String tool) {
    }

    /**
     * 근무 시간. 정하지 않은 칸은 null 이고 저장되지 않는다.
     *
     * @param from 그날 0시부터의 분
     * @param to   그날 0시부터의 분, 그 순간은 들지 않는다
     */
    public record WorkHours(List<DayOfWeek> days, Integer from, Integer to, String zone) {

        public WorkHours {
            days = days == null ? List.of() : List.copyOf(days);
        }
    }
}
