package com.daquv.quviagent.adapter;

/** {@link OrchestratorSession#say} 가 말을 어떻게 받았나. */
public enum SayMode {
    /** 도는 턴이 없어 새 턴을 시작했다. */
    STARTED,
    /** 도는 턴이 있어 다음 도구 경계에서 그 턴에 합류한다. */
    JOINED
}
