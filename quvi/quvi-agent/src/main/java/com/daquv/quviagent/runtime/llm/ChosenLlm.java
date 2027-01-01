package com.daquv.quviagent.runtime.llm;

import java.util.function.Supplier;

import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.llm.config.LlmOverride;
import com.daquv.quviagent.llm.config.NodeLlmConfigFactory;

/**
 * 대화가 고른 모델 이름·생각 수준을 배포의 LLM 위에 얹는다 — provider·주소·자격은 배포의 것 그대로다.
 *
 * <p>계약: 배포의 client 가 바뀌지 않았으면(자격 파일이 그대로면) 얹은 client 를 다시 만들지 않는다 — client 는 모델 창·이미지 판정
 * cache 를 쥐고 있다.
 */
public final class ChosenLlm implements Supplier<LlmClient> {

    private final Supplier<LlmClient> base;
    private final LlmOverride override;

    private LlmClient seen;
    private LlmClient derived;

    private ChosenLlm(Supplier<LlmClient> base, LlmOverride override) {
        this.base = base;
        this.override = override;
    }

    /** @return 아무것도 고르지 않았으면 {@code base} 그대로 */
    public static Supplier<LlmClient> over(Supplier<LlmClient> base, String model, String effort) {
        if (model == null && effort == null) {
            return base;
        }
        LlmOverride override = new LlmOverride();
        override.setModelName(model);
        override.setEffort(effort);
        return new ChosenLlm(base, override);
    }

    @Override
    public synchronized LlmClient get() {
        LlmClient client = base.get();
        if (client != seen) {
            // provider 를 바꾸지 않으므로 자격을 다시 읽을 일이 없다.
            derived = NodeLlmConfigFactory.resolveNodeLlmClient(client.getLlmConfig(), override,
                    client.getTransport());
            seen = client;
        }
        return derived;
    }
}
