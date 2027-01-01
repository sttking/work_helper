package com.daquv.quvi.service.federation;

/** 적합들이 나누는 작은 대칭 양의 정부호 행렬 풀이 — p 가 한 자릿수라 Cholesky 로 충분하다. */
final class Linalg {

    // 앞 열들의 성분을 지우고 남은 크기가 원래 열 크기의 이만큼도 안 되면 그 열은 앞 열들의 조합이다.
    private static final double RANK_TOL = 1e-9;

    private Linalg() {
    }

    /** 설계행렬(행마다 한 관측)의 열이 서로 일차독립이면 true. 능선(ridge)을 더하기 전의 행렬에서 물어야 한다. */
    static boolean hasFullColumnRank(double[][] x) {
        int n = x.length;
        int p = x[0].length;
        double[][] q = new double[p][];
        for (int j = 0; j < p; j++) {
            double[] col = new double[n];
            for (int i = 0; i < n; i++) {
                col[i] = x[i][j];
            }
            double original = norm(col);
            // 한 번 지운 뒤 한 번 더 지워(reorthogonalization) 거의 종속인 열이 반올림으로 남아 보이지 않게 한다.
            for (int pass = 0; pass < 2; pass++) {
                for (int k = 0; k < j; k++) {
                    double dot = 0;
                    for (int i = 0; i < n; i++) {
                        dot += q[k][i] * col[i];
                    }
                    for (int i = 0; i < n; i++) {
                        col[i] -= dot * q[k][i];
                    }
                }
            }
            double rest = norm(col);
            if (original == 0 || rest <= RANK_TOL * original) {
                return false;
            }
            for (int i = 0; i < n; i++) {
                col[i] /= rest;
            }
            q[j] = col;
        }
        return true;
    }

    private static double norm(double[] v) {
        double s = 0;
        for (double e : v) {
            s = Math.hypot(s, e);
        }
        return s;
    }

    /** @return 아래 삼각 L (A = L·Lᵀ). 양의 정부호가 아니면 null */
    static double[][] cholesky(double[][] a) {
        int p = a.length;
        double[][] l = new double[p][p];
        for (int i = 0; i < p; i++) {
            for (int j = 0; j <= i; j++) {
                double s = a[i][j];
                for (int k = 0; k < j; k++) {
                    s -= l[i][k] * l[j][k];
                }
                if (i == j) {
                    if (!(s > 0)) {
                        return null;
                    }
                    l[i][i] = Math.sqrt(s);
                } else {
                    l[i][j] = s / l[j][j];
                }
            }
        }
        return l;
    }

    /** A·x = b 를 A 의 Cholesky 인자 L 로 푼다. */
    static double[] solve(double[][] l, double[] b) {
        int p = b.length;
        double[] z = new double[p];
        for (int i = 0; i < p; i++) {
            double s = b[i];
            for (int k = 0; k < i; k++) {
                s -= l[i][k] * z[k];
            }
            z[i] = s / l[i][i];
        }
        double[] out = new double[p];
        for (int i = p - 1; i >= 0; i--) {
            double s = z[i];
            for (int k = i + 1; k < p; k++) {
                s -= l[k][i] * out[k];
            }
            out[i] = s / l[i][i];
        }
        return out;
    }

    static double[][] inverse(double[][] l) {
        int p = l.length;
        double[][] inv = new double[p][p];
        for (int j = 0; j < p; j++) {
            double[] e = new double[p];
            e[j] = 1;
            double[] col = solve(l, e);
            for (int i = 0; i < p; i++) {
                inv[i][j] = col[i];
            }
        }
        return inv;
    }
}
