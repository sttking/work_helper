package com.daquv.quvi.service.queryguard.gate.similarity.fingerprint;

import java.util.Arrays;
import java.util.Map;

/**
 * 한 질의의 WL 라벨 히스토그램 — pool 항목마다 하나씩 힙에 남는다.
 *
 * <p><b>라벨을 글자로 들지 않는다.</b> 라운드 1 이상의 라벨은 다이제스트 문자열이고, 코사인은
 * 라벨의 이름을 읽지 않고 두 지문의 키가 맞는지만 본다. 그래서 라벨 하나를 64비트 키로 줄이고
 * 오름차순 배열 둘로 든다 — 힙이 한 자릿수 줄고, 코사인은 병합 순회 한 번이 된다.
 *
 * <p><b>계약</b>: {@code keys} 는 오름차순이고 중복이 없다. {@link Cosine} 이 그 위에 얹혀 있다.
 */
public final class Fingerprint {

    private final long[] keys;
    private final int[] counts;
    private final double norm;

    private Fingerprint(long[] keys, int[] counts, double norm) {
        this.keys = keys;
        this.counts = counts;
        this.norm = norm;
    }

    /**
     * 라벨 글자 히스토그램을 키 배열로 줄인다.
     *
     * <p>같은 키로 줄어드는 라벨이 둘 이상이면 그 칸이 합쳐진다 — 64비트 충돌이라 실무 규모에서는
     * 일어나지 않지만, 일어나면 두 라벨을 하나로 세는 것이지 값이 깨지는 것은 아니다.
     */
    static Fingerprint of(Map<String, Integer> histogram) {
        long[] rawKeys = new long[histogram.size()];
        int[] rawCounts = new int[histogram.size()];
        int size = 0;
        for (Map.Entry<String, Integer> entry : histogram.entrySet()) {
            rawKeys[size] = WlFingerprint.key(entry.getKey());
            rawCounts[size] = entry.getValue();
            size++;
        }

        // JDK 에 두 primitive 배열을 함께 정렬하는 것이 없어 키만 정렬하고 개수는 이분 탐색으로 얹는다.
        // 칸 수가 node 수의 몇 배이고 키가 무작위라, 제곱 정렬은 큰 질의에서 판정 경로를 눈에 띄게 늘린다.
        long[] keys = rawKeys.clone();
        Arrays.sort(keys);
        int distinct = 0;
        for (int at = 0; at < size; at++) {
            if (distinct == 0 || keys[distinct - 1] != keys[at]) {
                keys[distinct++] = keys[at];
            }
        }
        int[] counts = new int[distinct];
        for (int at = 0; at < size; at++) {
            counts[Arrays.binarySearch(keys, 0, distinct, rawKeys[at])] += rawCounts[at];
        }

        long squares = 0;
        for (int at = 0; at < distinct; at++) {
            squares += (long) counts[at] * counts[at];
        }
        return new Fingerprint(trim(keys, distinct), counts, Math.sqrt(squares));
    }

    private static long[] trim(long[] values, int size) {
        if (values.length == size) {
            return values;
        }
        long[] trimmed = new long[size];
        System.arraycopy(values, 0, trimmed, 0, size);
        return trimmed;
    }

    long[] keys() {
        return keys;
    }

    int[] counts() {
        return counts;
    }

    public double norm() {
        return norm;
    }

    public int size() {
        return keys.length;
    }
}
