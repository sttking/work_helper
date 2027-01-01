package com.daquv.quviagent.askorder;

import java.util.List;
import java.util.Map;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.JsonProcessingException;

/**
 * 받는 사람의 카드에 서는 글 — {@link Asks.Request#body} 에 이 모양으로 담는다.
 *
 * @param reason  왜 묻고 무엇을 이미 찾아봤는가
 * @param options 비면 열린 질문이다
 * @param decision 답이 곧 서버의 쓰기인 물음이 부를 도구. 질문이면 null
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AskText(String question, String reason, List<String> options, Decision decision) {

    /**
     * 물은 에이전트가 고른 호출 — 받는 사람이 자기 권한으로 부르고, 무엇을 정하는지는 서버가 그 사람에게 묻는다.
     *
     * @param server 등록된 MCP Server 의 이름
     * @param tool   그 서버가 붙인 이름
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Decision(String server, String tool, Map<String, Object> arguments) {

        public Decision {
            arguments = arguments == null ? Map.of() : arguments;
        }
    }

    public AskText {
        options = options == null ? List.of() : List.copyOf(options);
    }

    public AskText(String question, String reason, List<String> options) {
        this(question, reason, options, null);
    }

    public String write() {
        try {
            return JsonMappers.DEFAULT.writeValueAsString(this);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    public static AskText of(Ask ask) {
        try {
            return JsonMappers.DEFAULT.readValue(ask.body(), AskText.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("the stored ask is not JSON", e);
        }
    }
}
