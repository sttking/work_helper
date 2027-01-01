package com.daquv.quvi.service.federation;

import java.util.Arrays;
import java.util.Comparator;

/**
 * Cox 비례위험 모형의 부분우도 최대화 계수와 표준오차 — Breslow 동점 처리, Newton 에 step-halving 을 더했다. 절편은 없다.
 *
 * <p>계수와 표준오차만 낸다: 위험비(exp)·p값·생존곡선은 조립 SQL 이 한다.
 */
final class CoxFit {

    private static final int MAX_ITER = 50;
    private static final double TOL = 1e-9;
    // 표준화한 x 에서 이만큼 커진 계수는 부분우도가 극대를 갖지 못한 것이다(한 변수가 사건 순서를 완전히 가른다).
    private static final double RUNAWAY = 30;

    record Fit(double[] estimate, double[] stdError) {
    }

    private CoxFit() {
    }

    /**
     * @param time  관찰 시간
     * @param event 1 = 사건, 0 = 중도 절단
     * @param x     행마다 [x1, …, xk] — 절편 열 없음
     * @throws AssemblyFunctionRefusal 사건이 없거나, 열이 종속이거나, 수렴하지 않을 때
     */
    static Fit fit(double[] time, int[] event, double[][] x) {
        int n = time.length;
        int p = x[0].length;
        double[] mean = new double[p];
        double[] sd = new double[p];
        for (int j = 0; j < p; j++) {
            for (int i = 0; i < n; i++) {
                mean[j] += x[i][j] / n;
            }
            double ss = 0;
            for (int i = 0; i < n; i++) {
                ss += (x[i][j] - mean[j]) * (x[i][j] - mean[j]);
            }
            sd[j] = Math.sqrt(ss / n);
            if (!(sd[j] > 0)) {
                throw declined("SINGULAR", "a constant x carries no information — drop it");
            }
        }
        double[][] z = new double[n][p];
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < p; j++) {
                z[i][j] = (x[i][j] - mean[j]) / sd[j];
            }
        }
        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) {
            order[i] = i;
        }
        Arrays.sort(order, Comparator.comparingDouble((Integer i) -> time[i]).reversed());

        double[] beta = new double[p];
        Pass current = pass(time, event, z, order, beta);
        for (int iter = 1; iter <= MAX_ITER; iter++) {
            double[][] chol = Linalg.cholesky(current.info);
            if (chol == null) {
                throw declined("SINGULAR", "x are linearly dependent (one column made from others) — drop the "
                        + "redundant x");
            }
            double[] delta = Linalg.solve(chol, current.gradient);
            double step = 1;
            double[] next = new double[p];
            Pass nextPass = null;
            for (int halving = 0; halving < 30; halving++) {
                for (int j = 0; j < p; j++) {
                    next[j] = beta[j] + step * delta[j];
                }
                nextPass = pass(time, event, z, order, next);
                if (nextPass.logLik >= current.logLik - 1e-12) {
                    break;
                }
                step /= 2;
            }
            double moved = 0;
            for (int j = 0; j < p; j++) {
                moved = Math.max(moved, Math.abs(next[j] - beta[j]));
                if (Math.abs(next[j]) > RUNAWAY) {
                    throw declined("NOT_CONVERGED", "a coefficient runs to infinity — an x orders the events almost "
                            + "perfectly (the partial likelihood has no maximum); drop it or fit without it");
                }
            }
            beta = next.clone();
            current = nextPass;
            if (moved < TOL) {
                double[][] cov = Linalg.inverse(Linalg.cholesky(current.info));
                double[] estimate = new double[p];
                double[] stdError = new double[p];
                for (int j = 0; j < p; j++) {
                    estimate[j] = beta[j] / sd[j];
                    stdError[j] = Math.sqrt(cov[j][j]) / sd[j];
                }
                return new Fit(estimate, stdError);
            }
        }
        throw declined("NOT_CONVERGED", "the fit did not converge in " + MAX_ITER + " iterations");
    }

    private record Pass(double logLik, double[] gradient, double[][] info) {
    }

    /** 시간이 큰 쪽부터 위험집합을 키우며 부분우도·기울기·정보행렬을 센다(사건 시각마다 한 번). */
    private static Pass pass(double[] time, int[] event, double[][] z, Integer[] order, double[] beta) {
        int n = time.length;
        int p = beta.length;
        double[] eta = new double[n];
        double etaMax = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < p; j++) {
                eta[i] += beta[j] * z[i][j];
            }
            etaMax = Math.max(etaMax, eta[i]);
        }
        double logLik = 0;
        double[] gradient = new double[p];
        double[][] info = new double[p][p];
        double s0 = 0;
        double[] s1 = new double[p];
        double[][] s2 = new double[p][p];
        int at = 0;
        while (at < n) {
            int to = at;
            while (to < n && time[order[to]] == time[order[at]]) {
                to++;
            }
            int deaths = 0;
            double[] deathX = new double[p];
            double deathEta = 0;
            for (int m = at; m < to; m++) {
                int i = order[m];
                double w = Math.exp(eta[i] - etaMax);
                s0 += w;
                for (int a = 0; a < p; a++) {
                    s1[a] += w * z[i][a];
                    for (int b = 0; b <= a; b++) {
                        s2[a][b] += w * z[i][a] * z[i][b];
                    }
                }
                if (event[i] == 1) {
                    deaths++;
                    deathEta += eta[i];
                    for (int a = 0; a < p; a++) {
                        deathX[a] += z[i][a];
                    }
                }
            }
            if (deaths > 0) {
                logLik += deathEta - deaths * (Math.log(s0) + etaMax);
                for (int a = 0; a < p; a++) {
                    gradient[a] += deathX[a] - deaths * s1[a] / s0;
                    for (int b = 0; b <= a; b++) {
                        info[a][b] += deaths * (s2[a][b] / s0 - s1[a] * s1[b] / (s0 * s0));
                    }
                }
            }
            at = to;
        }
        for (int a = 0; a < p; a++) {
            for (int b = a + 1; b < p; b++) {
                info[a][b] = info[b][a];
            }
        }
        return new Pass(logLik, gradient, info);
    }

    private static AssemblyFunctionRefusal declined(String reason, String message) {
        return new AssemblyFunctionRefusal(AssemblyFunctionRefusal.DECLINED,
                AssemblyFunctionCall.COX_FIT + " declined (" + reason + "): " + message);
    }
}
