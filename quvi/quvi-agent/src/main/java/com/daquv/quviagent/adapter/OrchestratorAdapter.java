package com.daquv.quviagent.adapter;

/** 오케스트레이터 하나(자체 루프·codex·claude)를 agent 에 잇는 어댑터. 오케스트레이터마다 구현 하나. */
public interface OrchestratorAdapter {

    /** {@code nativeloop | codex | claude}. */
    String id();

    Capabilities capabilities();

    /** 이 배포에서 웹 검색 도구를 내놓는가 — 배포 설정이 정해 {@link Capabilities} 와 따로 둔다. */
    default boolean webSearch() {
        return false;
    }

    /** 이 배포에서 주소로 웹 페이지를 읽는 도구를 내놓는가 — 웹 검색과 같은 배포 선택을 따른다. */
    default boolean webFetch() {
        return false;
    }

    /**
     * 이 사람의 작성란이 그림을 받아도 되는가 — 그 사람에게 그림 첨부가 열렸고 이 오케스트레이터의 모델이 그림을 받는다고 이미 알려져
     * 있을 때(CW-I20). 기다리지 않고 답한다: 모르는 모델은 false 이고 뒤에서 한 번 묻는다(LLM-I20).
     */
    default boolean takesImages(String person) {
        return takesImages(person, null);
    }

    /**
     * @param universeId 대화가 선 Universe — 그림 첨부의 하한선은 Universe 마다 다르다. {@code 0} 은 어느 Universe 에도 서지 않은 대화,
     *                   null 은 대화가 아직 없어 그 사람의 기본 Universe 를 따른다
     */
    default boolean takesImages(String person, Long universeId) {
        return false;
    }

    /**
     * 이 사람에게 그림 첨부가 열렸는가 — 배포 스위치와 하한선만 본다. 모델이 그림을 받지 않아도 그림은 파일로 붙는다(CW-I20).
     *
     * @param universeId {@link #takesImages(String, Long)} 의 것
     */
    default boolean admitsImages(String person, Long universeId) {
        return takesImages(person, universeId);
    }

    /**
     * 턴마다 모델이 받을 대화를 agent 의 저장소에서 다시 짓는가 — 그래야 질문 고치기가 화면과 맥락을 같은 자리에서 끊는다. 대화를
     * 오케스트레이터가 쥐는 어댑터(그 기록을 agent 가 고치지 못한다)는 false 이고, 그 대화의 질문 고치기는 거절된다.
     */
    default boolean rebuildsHistory() {
        return false;
    }

    /**
     * 오케스트레이터가 자기 세션 기록(transcript·thread)의 id 를 쥐는가 — 그렇다면 agent 가 그 id 를 저장하고 다시 열 때 돌려줘야 맥락이
     * 이어진다. 자체 루프는 agent 의 저장소가 기록이라 false 다.
     */
    default boolean keepsOwnSessionId() {
        return false;
    }

    /** 새 세션을 열거나 {@link OpenRequest#orchestratorSessionId()} 가 있으면 이어 연다. */
    OrchestratorSession open(OpenRequest request);
}
