package com.daquv.quviagent.mcp;

import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

/** {@code tools/call} 의 한 번의 결과 — 끝났거나, 서버가 사람의 답을 기다린다. */
public sealed interface McpCallResult {

    /**
     * 도구가 끝났다. {@code text} 는 content 블록을 이은 글.
     *
     * @param structured 서버가 함께 낸 {@code structuredContent}. 없으면 null — 모델에게 가지 않고 이 agent 가 읽는다
     * @param links      서버가 내용에 실은 {@code resource_link} — 같은 서버에서 {@code resources/read} 로 읽는 자원이다
     * @param images     서버가 내용에 실은 {@code image} 블록. {@code text} 에는 형식과 크기를 적은 표시만 남는다
     * @param content    서버가 낸 {@code content} 블록 그대로. 없으면 null
     */
    record Done(String text, JsonNode structured, List<ResourceLink> links, List<Image> images,
                JsonNode content) implements McpCallResult {

        public Done {
            links = links == null ? List.of() : List.copyOf(links);
            images = images == null ? List.of() : List.copyOf(images);
        }

        public Done(String text, JsonNode structured, List<ResourceLink> links, List<Image> images) {
            this(text, structured, links, images, null);
        }

        public Done(String text, JsonNode structured, List<ResourceLink> links) {
            this(text, structured, links, List.of());
        }

        public Done(String text) {
            this(text, null, List.of());
        }

        public Done(String text, JsonNode structured) {
            this(text, structured, List.of());
        }
    }

    /** 도구가 내준 자원 하나의 주소 — 내용은 싣지 않는다. 이름·형식은 서버가 적은 그대로(없으면 null)다. */
    record ResourceLink(String uri, String name, String mimeType) {
    }

    /** 도구가 결과에 실은 그림 하나. 형식은 서버가 적은 그대로(없으면 null)라 바이트와 다를 수 있다. */
    record Image(String mimeType, byte[] data) {
    }

    /**
     * 서버가 사람의 결정을 요구한다({@code input_required}). 같은 호출을 {@link McpAnswer} 와 함께 다시 보내야 이어진다.
     *
     * @param inputKey     서버가 이 물음에 붙인 키 — 답은 같은 키로 돌려준다
     * @param requestState 서버가 서명한 상태. 클라이언트는 열어 보지 않고 그대로 돌려준다
     */
    record InputRequired(String inputKey, Elicitation elicitation, String requestState) implements McpCallResult {
    }
}
