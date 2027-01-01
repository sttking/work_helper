package com.daquv.quviagent.sandbox;

/**
 * 턴이 끝나도 돌게 둔 명령 하나의 지금.
 *
 * @param exitCode {@link State#EXITED} 일 때만 있다
 * @param tail     stdout·stderr 의 끝부분. 쓴 것이 없으면 빈 글
 */
public record LeftCommand(State state, Integer exitCode, String tail) {

    public enum State {
        RUNNING,
        EXITED,
        /** 종료 코드를 남기지 못하고 없어졌다 — 컨테이너가 멈췄거나 바뀌었거나, 명령이 죽임을 당했다. */
        GONE
    }
}
