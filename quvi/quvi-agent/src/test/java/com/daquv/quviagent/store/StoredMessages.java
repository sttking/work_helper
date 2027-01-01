package com.daquv.quviagent.store;

import java.util.Arrays;
import java.util.List;

import com.daquv.quviagent.llm.dto.LlmMessage;

/**
 * 시험용 — 모델이 받는 메시지를 대화 기록이 쓰는 글꼴(JSON)로 저장했다 꺼낸다. quvi-data 의 {@code StoredMessages} 를 부르던 llm 시험이
 * agent 의 기록 경로({@code MessageJson})를 지나게 하는 다리다.
 */
public final class StoredMessages {

    private StoredMessages() {
    }

    public static String serialize(List<LlmMessage> messages) {
        return MessageJson.write(messages);
    }

    public static List<LlmMessage> deserialize(String json) {
        return Arrays.asList(MessageJson.read(json, LlmMessage[].class));
    }
}
