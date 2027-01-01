package com.daquv.quvi.service.queryguard.gate.similarity.fingerprint;

/** WL 라벨 히스토그램 사이의 코사인. */
public final class Cosine {

    private Cosine() {
    }

    /**
     * [0, 1]. 히스토그램 성분이 음이 아니라 음수로 내려가지 않는다.
     *
     * <p><b>내적은 정수로 누산한다</b> — 부동소수로 더하면 더하는 순서가 값을 가른다. 나눗셈
     * 한 번만 부동소수이므로 같은 두 지문은 어디서 재도 같은 비트를 낸다.
     */
    public static double of(Fingerprint a, Fingerprint b) {
        double aNorm = a.norm();
        double bNorm = b.norm();
        if (aNorm == 0.0 || bNorm == 0.0) {
            return 0.0;
        }
        long[] aKeys = a.keys();
        long[] bKeys = b.keys();
        int[] aCounts = a.counts();
        int[] bCounts = b.counts();
        long dot = 0;
        int at = 0;
        int other = 0;
        while (at < aKeys.length && other < bKeys.length) {
            if (aKeys[at] < bKeys[other]) {
                at++;
            } else if (aKeys[at] > bKeys[other]) {
                other++;
            } else {
                dot += (long) aCounts[at] * bCounts[other];
                at++;
                other++;
            }
        }
        if (dot == 0) {
            return 0.0;
        }
        return dot / (aNorm * bNorm);
    }
}
