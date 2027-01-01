package com.daquv.quvi.service.federation;

/**
 * 다중 선형 회귀의 최소제곱 계수와 표준오차 — Householder QR 로 푼다(정규방정식은 조건수를 제곱한다). 열 0 은 절편이다.
 *
 * <p>계수와 표준오차만 낸다: 잔차·R²·예측·p값은 조립 SQL 이 한다(자유도는 행 수 − 항 수).
 */
final class LinearFit {

    // 앞 열들을 지우고 남은 크기가 원래 열 크기의 이만큼도 안 되면 그 열은 앞 열들의 조합이다.
    private static final double RANK_TOL = 1e-9;

    record Fit(double[] estimate, double[] stdError) {
    }

    private LinearFit() {
    }

    /**
     * @param x 행마다 [1, x1, …, xk] — 열 0 은 절편 1
     * @throws AssemblyFunctionRefusal 열이 서로 종속이거나 잔차가 전부 0 일 때
     */
    static Fit fit(double[][] x, double[] y) {
        int n = y.length;
        int p = x[0].length;
        double[][] a = new double[n][];
        for (int i = 0; i < n; i++) {
            a[i] = x[i].clone();
        }
        double[] b = y.clone();
        double[] columnNorm = new double[p];
        for (int j = 0; j < p; j++) {
            for (int i = 0; i < n; i++) {
                columnNorm[j] = Math.hypot(columnNorm[j], a[i][j]);
            }
        }
        for (int k = 0; k < p; k++) {
            double norm = 0;
            for (int i = k; i < n; i++) {
                norm = Math.hypot(norm, a[i][k]);
            }
            if (columnNorm[k] == 0 || norm <= RANK_TOL * columnNorm[k]) {
                throw declined("SINGULAR", "x are linearly dependent (a constant column, or one column "
                        + "made from others) — drop the redundant x");
            }
            double alpha = a[k][k] > 0 ? -norm : norm;
            double[] v = new double[n - k];
            v[0] = a[k][k] - alpha;
            for (int i = k + 1; i < n; i++) {
                v[i - k] = a[i][k];
            }
            double vv = 0;
            for (double e : v) {
                vv += e * e;
            }
            if (vv > 0) {
                for (int j = k; j < p; j++) {
                    reflect(a, v, vv, k, j);
                }
                double dot = 0;
                for (int i = k; i < n; i++) {
                    dot += v[i - k] * b[i];
                }
                double f = 2 * dot / vv;
                for (int i = k; i < n; i++) {
                    b[i] -= f * v[i - k];
                }
            }
            a[k][k] = alpha;
        }
        double rss = 0;
        for (int i = p; i < n; i++) {
            rss += b[i] * b[i];
        }
        double ySquares = 0;
        for (double v : y) {
            ySquares += v * v;
        }
        // 정확히 0 이 아니라 반올림 잔여만 남은 적합도 완전 적합이다.
        if (!(rss > 1e-20 * ySquares)) {
            throw declined("PERFECT_FIT", "y is an exact combination of x, so there is no residual to measure the "
                    + "error by — check that y is not made from x");
        }
        double[] beta = new double[p];
        for (int i = p - 1; i >= 0; i--) {
            double s = b[i];
            for (int j = i + 1; j < p; j++) {
                s -= a[i][j] * beta[j];
            }
            beta[i] = s / a[i][i];
        }
        double[][] inv = upperInverse(a, p);
        double sigma = Math.sqrt(rss / (n - p));
        double[] se = new double[p];
        for (int j = 0; j < p; j++) {
            double s = 0;
            for (int k = j; k < p; k++) {
                s += inv[j][k] * inv[j][k];
            }
            se[j] = sigma * Math.sqrt(s);
        }
        return new Fit(beta, se);
    }

    private static void reflect(double[][] a, double[] v, double vv, int k, int j) {
        double dot = 0;
        for (int i = k; i < a.length; i++) {
            dot += v[i - k] * a[i][j];
        }
        double f = 2 * dot / vv;
        for (int i = k; i < a.length; i++) {
            a[i][j] -= f * v[i - k];
        }
    }

    private static double[][] upperInverse(double[][] r, int p) {
        double[][] inv = new double[p][p];
        for (int c = 0; c < p; c++) {
            for (int i = c; i >= 0; i--) {
                double s = i == c ? 1 : 0;
                for (int j = i + 1; j <= c; j++) {
                    s -= r[i][j] * inv[j][c];
                }
                inv[i][c] = s / r[i][i];
            }
        }
        return inv;
    }

    private static AssemblyFunctionRefusal declined(String reason, String message) {
        return new AssemblyFunctionRefusal(AssemblyFunctionRefusal.DECLINED,
                AssemblyFunctionCall.LINEAR_FIT + " declined (" + reason + "): " + message);
    }
}
