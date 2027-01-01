package com.daquv.quviagent.llm.gpt;

import java.util.List;
import java.util.Map;

import com.daquv.quviagent.llm.dto.LlmResponse;

/**
 * 한 Responses API 응답의 {@code output} item 들을 받은 순서 그대로 담은 것 — {@code rawProviderContent} 로
 * assistant 메시지에 실려 다음 요청에서 그 turn 자리에 되돌아간다.
 *
 * <p>why: 요청이 {@code store:false} 라 서버는 앞 turn 을 기억하지 않는다. tool loop 동안 추론을 잇게 하는 것은
 * 우리가 되돌려 보내는 {@code reasoning} item({@code encrypted_content})뿐이고, assistant {@code message}
 * 의 {@code phase} 도 원래 값이 있어야 중간 발화를 최종 답으로 오인하지 않는다.
 *
 * <p>함정: reasoning item 은 뒤따르던 item(function_call·message)과 떨어지면 API 가 요청을 거부한다 — 순서를
 * 바꾸거나 reasoning 만 모아 앞에 두지 않는다.
 */
public record ResponsesOutputItems(List<Map<String, Object>> items, String model) {

    public ResponsesOutputItems(List<Map<String, Object>> items) {
        this(items, null);
    }

    /** {@code response} 의 item 에 그것을 낸 요청의 model 이름을 붙인다 — 응답이 돌려주는 이름은 배포 별칭과 다를 수 있다. */
    static void tag(LlmResponse response, String requestedModel) {
        if (response != null && response.getRawProviderContent() instanceof ResponsesOutputItems items) {
            response.setRawProviderContent(new ResponsesOutputItems(items.items(), requestedModel));
        }
    }

    /**
     * 이 item 들을 {@code requestedModel} 요청에 되돌려도 되는가. 저장된 대화는 node 의 model 이 바뀐 뒤에도 이어지는데,
     * 암호화된 추론은 그것을 낸 model 의 것이라 다른 model 에 보내지 않는다. 낸 model 을 모르면 되돌린다.
     */
    public boolean echoesTo(String requestedModel) {
        return model == null || requestedModel == null || model.equals(requestedModel);
    }
}
