package com.daquv.quviagent.voice;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.daquv.quviagent.llm.gemini.GeminiLive;

/** 한 번의 말이 얼마나 높은 소리였는가. 온 차례대로 소리를 받아 숫자만 남긴다 — 소리는 갖고 있지 않는다. */
final class VoicePitch {

    // 24kHz 를 셋씩 묶어 8kHz 로 본다 — 사람 목소리의 높이에는 넉넉하다.
    private static final int GROUP = 3;
    private static final int RATE = GeminiLive.OUTPUT_RATE / GROUP;
    private static final int WINDOW = RATE * 4 / 100;
    private static final int STEP = RATE / 10;
    private static final int SHORTEST = RATE / 400;
    private static final int LONGEST = RATE / 70;
    private static final double VOICED = 0.6;
    private static final double QUIETEST = 200;

    /** @param hz 가운데 값. @param low·high 아래·위 십분의 일을 뺀 폭 */
    record Range(int hz, int low, int high) {
    }

    private final double[] step = new double[STEP];
    private final List<Double> found = new ArrayList<>();
    private int filled;
    private int grouped;
    private double sum;
    private int half = -1;

    /** 16-bit little-endian mono, {@link GeminiLive#OUTPUT_RATE}. 조각은 표본 가운데서 나뉘어도 된다. */
    void hear(byte[] pcm) {
        for (byte b : pcm) {
            if (half < 0) {
                half = b & 0xff;
                continue;
            }
            sum += (short) (half | (b << 8));
            half = -1;
            if (++grouped == GROUP) {
                step[filled++] = sum / GROUP;
                sum = 0;
                grouped = 0;
                if (filled == STEP) {
                    measure();
                    filled = 0;
                }
            }
        }
    }

    /** 말소리가 없었으면 null. */
    Range range() {
        if (found.isEmpty()) {
            return null;
        }
        List<Double> sorted = new ArrayList<>(found);
        Collections.sort(sorted);
        int last = sorted.size() - 1;
        return new Range((int) Math.round(sorted.get(last / 2)), (int) Math.round(sorted.get(last / 10)),
                (int) Math.round(sorted.get(last - last / 10)));
    }

    private void measure() {
        double[] match = new double[LONGEST + 2];
        double best = 0;
        for (int lag = SHORTEST - 1; lag <= LONGEST + 1; lag++) {
            match[lag] = matchAt(lag);
            if (lag >= SHORTEST && lag <= LONGEST) {
                best = Math.max(best, match[lag]);
            }
        }
        if (best < VOICED) {
            return;
        }
        // 두 배, 세 배의 주기도 똑같이 맞는다 — 가장 짧은 것이 그 소리의 높이다.
        for (int lag = SHORTEST; lag <= LONGEST; lag++) {
            if (match[lag] >= 0.9 * best && match[lag] >= match[lag - 1] && match[lag] >= match[lag + 1]) {
                found.add((double) RATE / lag);
                return;
            }
        }
    }

    private double matchAt(int lag) {
        double both = 0;
        double here = 0;
        double there = 0;
        for (int i = 0; i < WINDOW; i++) {
            both += step[i] * step[i + lag];
            here += step[i] * step[i];
            there += step[i + lag] * step[i + lag];
        }
        return here < QUIETEST * QUIETEST * WINDOW ? 0 : both / Math.sqrt(here * there + 1);
    }
}
