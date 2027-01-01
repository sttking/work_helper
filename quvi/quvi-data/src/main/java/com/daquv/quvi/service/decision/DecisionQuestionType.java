package com.daquv.quvi.service.decision;

/** Decision Node 가 묻는 꼴. */
public enum DecisionQuestionType {
    /** 고정된 K 개 중 하나. */
    CHOICE,
    /** 후보마다 예/아니오 — 후보가 바뀌고 정답이 여럿일 수 있는 판정. */
    YES_NO,
    /** 순서 있는 등급. */
    SCORE
}
