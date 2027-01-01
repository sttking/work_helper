package com.daquv.quviagent.relay;

/** 대화가 그 사람의 PC 파일을 읽은 적이 있는가 — 한 번 읽었으면 대화가 있는 동안 참이다. */
@FunctionalInterface
public interface PcFileReads {

    PcFileReads NONE = sessionId -> false;

    /** @param sessionId 대화 밖의 호출이면 null */
    boolean hasRead(String sessionId);
}
