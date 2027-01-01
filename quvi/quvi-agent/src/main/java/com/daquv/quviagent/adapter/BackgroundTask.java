package com.daquv.quviagent.adapter;

import java.util.List;

/**
 * 턴 뒤에도 도는 백그라운드 작업 하나 — 오케스트레이터가 말한 만큼만 안다. 말하지 않은 칸은 null 이다.
 *
 * @param kind      오케스트레이터가 부르는 종류({@code local_bash}·{@code local_agent}·{@code local_workflow} …), 샌드박스에 띄워 둔 명령이면
 *                  {@link #LEFT_COMMAND}
 * @param agent     서브에이전트의 종류
 * @param workflow  오케스트레이터 자신의 워크플로 이름
 * @param startedAt epoch ms
 * @param detail    서브에이전트가 받은 지시, 또는 띄워 둔 명령
 */
public record BackgroundTask(String id, String kind, String title, String agent, String workflow, Long startedAt,
                             Long tokens, Integer toolCalls, String lastTool, String summary, String detail) {

    public static final String LEFT_COMMAND = "command";

    /** @param unlisted 돌지만 무엇인지 말하지 못하는 작업의 수 — 하나씩 멈추지도 못한다 */
    public record Running(List<BackgroundTask> tasks, int unlisted) {

        public static final Running NONE = new Running(List.of(), 0);

        public Running {
            tasks = List.copyOf(tasks);
        }
    }
}
