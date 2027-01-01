package com.daquv.quviagent.adapter;

/**
 * 어댑터가 선언하는 기능. 합류·질문 대기·중지는 필수라 늘 true 다 — 못 하는 오케스트레이터는 어댑터가 될 수 없다.
 * 화면은 이 값만 본다.
 *
 * @param toolInterrupt 걸린 도구 호출 하나만 끊을 수 있다({@link OrchestratorSession#interruptTool})
 * @param shell {@code "interpreter"} 또는 {@code "process"}. 셸이 없으면 null
 */
public record Capabilities(boolean join, boolean question, boolean interrupt, boolean toolInterrupt,
                           boolean subagents, boolean background, boolean compaction, boolean usage,
                           boolean modelSwitch, boolean codeExecution, String shell) {

    public Capabilities {
        if (!join || !question || !interrupt) {
            throw new IllegalArgumentException("join·question·interrupt 는 어댑터의 필수 기능이다");
        }
        if (shell != null && !shell.equals("interpreter") && !shell.equals("process")) {
            throw new IllegalArgumentException("shell 은 interpreter|process|null 이다: " + shell);
        }
    }
}
