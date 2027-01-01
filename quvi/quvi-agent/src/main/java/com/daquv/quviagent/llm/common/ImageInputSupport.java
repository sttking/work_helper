package com.daquv.quviagent.llm.common;

import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.content.ImagePart;
import com.daquv.quviagent.llm.dto.content.LlmContent;
import com.daquv.quviagent.llm.dto.content.TextPart;

/**
 * 모델이 이미지 입력을 받는지 — 프로세스 전역. key 는 {@code modelType|urlSpec|modelName}.
 *
 * <p>provider 종류로는 정할 수 없다: 같은 vLLM·Vertex 에 vision 모델도 글만 받는 모델도 올라가고, vLLM 은
 * {@code --served-model-name} 으로 이름을 마음대로 붙여 모델명 표로도 못 맞힌다. 그래서 작은 그림 1장을 실제로
 * 보내 보고 provider 의 답으로 정한다 — 모델당 한 번, 그림을 실제로 보일 때 처음 묻는다.
 *
 * <p>static 인 이유는 {@link ModelTokenCalibration} 과 같다 — {@code LlmClient} 는 bean 이 아니라 호출 측마다
 * 조립된다. 영속하지 않는다: 재기동 뒤 첫 그림에서 다시 한 번 묻는다.
 */
public final class ImageInputSupport {

    public enum Verdict {
        ACCEPTS, REFUSES,
        /** 그림 때문인지 알 수 없는 실패(timeout·5xx·인증) — 캐시하지 않고 다음 그림에서 다시 묻는다. */
        UNKNOWN
    }

    // 64×64 흰 PNG. 1×1 은 안 된다 — Qwen-VL 계열 전처리는 한 변이 28px 보다 작은 그림을 오류로 거부한다
    private static final byte[] PROBE_PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAIAAAAlC+aJAAAAS0lEQVR42u3PMQ0AAAwDoPo33UrYvQQckD4XAQEBAQEBAQEBAQEBAQEB"
                    + "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAYHLAMpT0sIcNbcEAAAAAElFTkSuQmCC");

    private static final CapabilityCache CACHE = new CapabilityCache("모델 이미지 입력", "ACCEPTS", "REFUSES");

    private ImageInputSupport() {
    }

    public static LlmRequest probeRequest() {
        LlmMessage msg = LlmMessage.userMultimodal(List.<LlmContent>of(
                TextPart.of("Reply with the single word OK."),
                ImagePart.ofBytes("image/png", PROBE_PNG)));
        return LlmRequest.builder().messages(List.of(msg)).build();
    }

    /** 그림을 실은 요청의 실패를 판정으로 옮긴다. */
    public static Verdict verdictOf(Throwable failure) {
        return verdict(CapabilityCache.answerOf(failure, cause -> {
            if (cause instanceof ImagesUnsupportedException) {
                return CapabilityCache.Answer.NO;
            }
            // ContextOverflowException 은 거르지 않는다 — 413·400 을 감싼 것이라 cause 의 status 가 정한다
            return null;
        }));
    }

    /**
     * 아는 답이 있으면 그 답, 없으면 {@code probe} 로 한 번 묻는다. 알 수 없으면 받는 것으로 둔다 — 그 실패는
     * 그림과 무관해서, 받지 않는다고 답하면 그림을 받는 모델에서 사용자에게 틀린 안내가 간다.
     *
     * @param probe 블로킹 호출. key 당 한 번만 부른다(UNKNOWN 이면 다음에 다시)
     */
    public static boolean accepts(LlmConfig config, Supplier<Verdict> probe) {
        Verdict known = verdict(CACHE.recorded(config.modelKey()));
        if (known != Verdict.UNKNOWN) {
            return known == Verdict.ACCEPTS;
        }
        return probeAndRecord(config, probe) != Verdict.REFUSES;
    }

    /**
     * 지금 물어 답을 심는다 — 있던 답을 덮어쓴다(모델을 바꿔 다시 테스트한 경우). 묻는 동안과 그림과 무관하게 실패한
     * 뒤 {@link CapabilityCache#RETRY_BACKOFF} 동안은 {@link #acceptsWithoutWaiting} 이 같은 모델을 다시 묻지 않는다.
     *
     * @param probe 블로킹 호출
     */
    public static Verdict probeAndRecord(LlmConfig config, Supplier<Verdict> probe) {
        return verdict(CACHE.probeAndRecord(config.modelKey(), () -> answer(probe.get())));
    }

    /**
     * 기다리지 않고 답만 읽는다 — 아는 답이 없으면 {@code false} 를 돌려주고, 한 모델에 하나만 백그라운드로 물어 둔다. 사람이
     * 그림을 올리기 전에 답해야 하는 자리(첨부 고르기)의 읽기다: 모르거나 묻는 중이거나 실패했으면 그림을 내밀지 않는다.
     * {@link #accepts} 는 모르면 받는 것으로 두지만 그것은 그림을 실제로 보이는 자리의 규칙이다.
     *
     * @param probe 논블로킹 호출. 부르는 즉시 돌려주고 답은 나중에 온다
     */
    public static boolean acceptsWithoutWaiting(LlmConfig config, Supplier<CompletableFuture<Verdict>> probe) {
        return acceptsWithoutWaiting(config, probe, Instant.now());
    }

    static boolean acceptsWithoutWaiting(LlmConfig config, Supplier<CompletableFuture<Verdict>> probe, Instant now) {
        String key = config.modelKey();
        Verdict known = verdict(CACHE.recorded(key));
        if (known != Verdict.UNKNOWN) {
            return known == Verdict.ACCEPTS;
        }
        if (!CACHE.resting(key, now)) {
            CACHE.joinOrStart(key, () -> asking(probe));
        }
        return false;
    }

    public static void forget(LlmConfig config) {
        CACHE.forget(config.modelKey());
    }

    private static CompletableFuture<CapabilityCache.Answer> asking(Supplier<CompletableFuture<Verdict>> probe) {
        CompletableFuture<Verdict> asked = probe.get();
        return asked == null ? null : asked.thenApply(ImageInputSupport::answer);
    }

    private static CapabilityCache.Answer answer(Verdict verdict) {
        if (verdict == null) {
            return CapabilityCache.Answer.UNKNOWN;
        }
        return switch (verdict) {
            case ACCEPTS -> CapabilityCache.Answer.YES;
            case REFUSES -> CapabilityCache.Answer.NO;
            case UNKNOWN -> CapabilityCache.Answer.UNKNOWN;
        };
    }

    private static Verdict verdict(CapabilityCache.Answer answer) {
        return switch (answer) {
            case YES -> Verdict.ACCEPTS;
            case NO -> Verdict.REFUSES;
            case UNKNOWN -> Verdict.UNKNOWN;
        };
    }
}
