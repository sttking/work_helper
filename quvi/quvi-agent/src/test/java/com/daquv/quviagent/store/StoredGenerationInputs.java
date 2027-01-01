package com.daquv.quviagent.store;

import java.util.Map;

/** 시험용 — 다른 패키지의 시험이 LLM 호출 하나가 모델에게 보낸 입력을 기록에서 전체로 읽는 다리다. */
public final class StoredGenerationInputs {

    private StoredGenerationInputs() {
    }

    public static Map<String, String> of(SessionStore store, String generationId) {
        return ((DbSessionStore) store).generationInput(generationId);
    }
}
