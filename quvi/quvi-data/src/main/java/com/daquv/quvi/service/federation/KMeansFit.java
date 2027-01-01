package com.daquv.quvi.service.federation;

import java.util.Arrays;
import java.util.Random;

/**
 * k-means 군집의 중심 — k-means++ 로 시작해 Lloyd 를 돌리고 여러 시작 가운데 관성(군집 내 제곱합)이 가장 작은 것을 고른다.
 *
 * <p>같은 입력은 같은 중심을 낸다: 행을 사전순으로 세우고 시작마다 고정된 씨앗을 쓴다. 군집 번호는 중심의 첫 좌표 순이다.
 * 중심과 크기만 낸다 — 점마다 어느 군집인지는 그 표를 읽는 SQL 이 가장 가까운 중심으로 고른다.
 */
final class KMeansFit {

    private static final int STARTS = 10;
    private static final int MAX_ITER = 300;
    /**
     * 한 호출이 쓸 수 있는 거리 계산량(점 × 중심 × 차원 의 합). 요청 스레드에서 도는 계산이라 시작 10회 × 반복 300회를 다 돌면 큰
     * 입력에서 분 단위가 된다. 벽시계가 아니라 계산량으로 묶는 것은 같은 입력이 늘 같은 결과(중심이든 거절이든)를 내게 하려는 것이다.
     */
    static final long MAX_WORK = 5_000_000_000L;

    record Fit(double[][] centers, int[] sizes) {
    }

    private KMeansFit() {
    }

    /**
     * @param points 행마다 [x1, …, xd]
     * @throws AssemblyFunctionRefusal 서로 다른 점이 k 개 미만일 때, 계산량이 {@link #MAX_WORK} 를 넘을 때
     */
    static Fit fit(double[][] points, int k) {
        return fit(points, k, MAX_WORK);
    }

    static Fit fit(double[][] points, int k, long maxWork) {
        double[][] sorted = points.clone();
        Arrays.sort(sorted, (a, b) -> Arrays.compare(a, b));
        int distinct = 0;
        for (int i = 0; i < sorted.length; i++) {
            if (i == 0 || !Arrays.equals(sorted[i], sorted[i - 1])) {
                distinct++;
            }
        }
        if (distinct < k) {
            throw new AssemblyFunctionRefusal(AssemblyFunctionRefusal.DECLINED, AssemblyFunctionCall.KMEANS_FIT
                    + " declined (TOO_FEW_DISTINCT): only " + distinct + " distinct points for k = " + k
                    + " — lower k");
        }
        double[][] bestCenters = null;
        int[] bestSizes = null;
        double bestInertia = Double.POSITIVE_INFINITY;
        // seed 와 assign 은 한 번에 점 × 중심 × 차원 만큼 거리를 잰다.
        long pass = (long) sorted.length * k * sorted[0].length;
        long work = 0;
        for (int start = 0; start < STARTS; start++) {
            work = spend(work, pass, maxWork, sorted.length, k);
            double[][] centers = seed(sorted, k, new Random(start));
            int[] label = new int[sorted.length];
            Arrays.fill(label, -1);
            for (int iter = 0; iter < MAX_ITER; iter++) {
                work = spend(work, pass, maxWork, sorted.length, k);
                boolean changed = assign(sorted, centers, label);
                recenter(sorted, centers, label);
                if (!changed) {
                    break;
                }
            }
            work = spend(work, pass, maxWork, sorted.length, k);
            assign(sorted, centers, label);
            double inertia = 0;
            int[] sizes = new int[k];
            for (int i = 0; i < sorted.length; i++) {
                inertia += squared(sorted[i], centers[label[i]]);
                sizes[label[i]]++;
            }
            if (inertia < bestInertia * (1 - 1e-12)) {
                bestInertia = inertia;
                bestCenters = centers;
                bestSizes = sizes;
            }
        }
        // 제곱합이 넘쳐 Infinity·NaN 이면 어느 시작도 위 비교를 넘지 못한다.
        if (bestCenters == null) {
            throw new AssemblyFunctionRefusal(AssemblyFunctionRefusal.DECLINED, AssemblyFunctionCall.KMEANS_FIT
                    + " declined (NOT_CONVERGED): values are too large to measure distances — rescale x in the"
                    + " input SELECT");
        }
        Integer[] order = new Integer[k];
        for (int c = 0; c < k; c++) {
            order[c] = c;
        }
        double[][] centers = bestCenters;
        Arrays.sort(order, (a, b) -> Arrays.compare(centers[a], centers[b]));
        double[][] outCenters = new double[k][];
        int[] outSizes = new int[k];
        for (int c = 0; c < k; c++) {
            outCenters[c] = bestCenters[order[c]];
            outSizes[c] = bestSizes[order[c]];
        }
        return new Fit(outCenters, outSizes);
    }

    private static long spend(long work, long pass, long maxWork, int n, int k) {
        if (work + pass > maxWork) {
            throw new AssemblyFunctionRefusal(AssemblyFunctionRefusal.DECLINED, AssemblyFunctionCall.KMEANS_FIT
                    + " declined (TOO_MUCH_WORK): clustering " + n + " rows into k = " + k + " did not settle within "
                    + "the computation one call may use — sample rows in the input SELECT (USING SAMPLE), use fewer x, "
                    + "or lower k");
        }
        return work + pass;
    }

    private static double[][] seed(double[][] points, int k, Random random) {
        int n = points.length;
        double[][] centers = new double[k][];
        centers[0] = points[random.nextInt(n)].clone();
        double[] nearest = new double[n];
        Arrays.fill(nearest, Double.POSITIVE_INFINITY);
        for (int c = 1; c < k; c++) {
            double total = 0;
            // 앞선 중심까지의 최솟값에 새 중심 하나만 견준다 — 중심마다 처음부터 다시 재면 seed 가 k² 에 비례한다.
            for (int i = 0; i < n; i++) {
                nearest[i] = Math.min(nearest[i], squared(points[i], centers[c - 1]));
                total += nearest[i];
            }
            double pick = random.nextDouble() * total;
            int chosen = n - 1;
            double running = 0;
            for (int i = 0; i < n; i++) {
                running += nearest[i];
                if (running >= pick && nearest[i] > 0) {
                    chosen = i;
                    break;
                }
            }
            centers[c] = points[chosen].clone();
        }
        return centers;
    }

    private static boolean assign(double[][] points, double[][] centers, int[] label) {
        boolean changed = false;
        for (int i = 0; i < points.length; i++) {
            int best = 0;
            double bestD = Double.POSITIVE_INFINITY;
            for (int c = 0; c < centers.length; c++) {
                double d = squared(points[i], centers[c]);
                if (d < bestD) {
                    bestD = d;
                    best = c;
                }
            }
            if (label[i] != best) {
                label[i] = best;
                changed = true;
            }
        }
        return changed;
    }

    private static void recenter(double[][] points, double[][] centers, int[] label) {
        int k = centers.length;
        int d = centers[0].length;
        double[][] sum = new double[k][d];
        int[] count = new int[k];
        for (int i = 0; i < points.length; i++) {
            count[label[i]]++;
            for (int j = 0; j < d; j++) {
                sum[label[i]][j] += points[i][j];
            }
        }
        for (int c = 0; c < k; c++) {
            if (count[c] > 0) {
                for (int j = 0; j < d; j++) {
                    centers[c][j] = sum[c][j] / count[c];
                }
                continue;
            }
            // 빈 군집은 자기 중심에서 가장 먼 점으로 다시 세운다.
            int far = 0;
            double farD = -1;
            for (int i = 0; i < points.length; i++) {
                double dist = squared(points[i], centers[label[i]]);
                if (dist > farD) {
                    farD = dist;
                    far = i;
                }
            }
            centers[c] = points[far].clone();
        }
    }

    private static double squared(double[] a, double[] b) {
        double s = 0;
        for (int j = 0; j < a.length; j++) {
            s += (a[j] - b[j]) * (a[j] - b[j]);
        }
        return s;
    }
}
