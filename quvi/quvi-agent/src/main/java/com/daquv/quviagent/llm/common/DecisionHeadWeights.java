package com.daquv.quviagent.llm.common;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;


/**
 * Decision Head 의 가중치 — 답 자리 hidden state {@code h} 에 대해 {@code z_k = logit(label_k) + A_k·((h - mean)/scale) + b_k}.
 * {@code logit(label_k)} 은 모델의 lm_head 행이라 여기 없다(고정). 저장은 숫자 행이고(DecisionHeadParam), base64 는 decoding
 * processor 에 보낼 때만 쓰는 전송 모양이다({@link #payload()}).
 *
 * @param a K×dim, 선택지 순서대로 행을 잇는다
 */
public record DecisionHeadWeights(int dim, List<String> labels, float[] a, double[] b, float[] mean, float[] scale) {

    public DecisionHeadWeights {
        labels = List.copyOf(labels);
        if (a.length != labels.size() * dim || b.length != labels.size() || mean.length != dim
                || scale.length != dim) {
            throw new IllegalArgumentException("head shape does not match dim " + dim + " × " + labels.size());
        }
    }

    /** 요청 payload 의 {@code decision.head}. */
    public Map<String, Object> payload() {
        Map<String, Object> head = new LinkedHashMap<>();
        head.put("dim", dim);
        head.put("A", encode(a));
        List<Double> bias = new ArrayList<>();
        for (double v : b) {
            bias.add(v);
        }
        head.put("b", bias);
        head.put("mean", encode(mean));
        head.put("scale", encode(scale));
        return head;
    }

    public static String encode(float[] values) {
        ByteBuffer buf = ByteBuffer.allocate(values.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (float v : values) {
            buf.putFloat(v);
        }
        return Base64.getEncoder().encodeToString(buf.array());
    }

    public static float[] decode(String base64) {
        ByteBuffer buf = ByteBuffer.wrap(Base64.getDecoder().decode(base64)).order(ByteOrder.LITTLE_ENDIAN);
        float[] out = new float[buf.remaining() / 4];
        for (int i = 0; i < out.length; i++) {
            out[i] = buf.getFloat();
        }
        return out;
    }
}
