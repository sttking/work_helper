package com.daquv.quvi.service.federation;

/**
 * 로지스틱 회귀의 최대우도 계수와 표준오차 — Newton(IRLS) 에 step-halving 을 더했다. 열 0 은 절편이다.
 *
 * <p>계수와 표준오차만 낸다: 분할·점수·순위는 조립 SQL 이 한다.
 */
final class LogisticFit {

    private static final int MAX_ITER = 100;
    private static final double TOL = 1e-8;
    // 순수 IRLS 는 완전 분리에서 계수가 무한으로 달아나 끝나지 않는다 — 그래서 MLE 와 구별되지 않을 만큼 작은 벌점을 건다.
    // 분리 판정은 벌점을 1000 배 줄인 두 적합의 선형 점수가 벌어지는지로 본다: MLE 가 있으면 차이는 벌점에 비례해 작고,
    // (준)완전 분리면 경계 쪽 점수가 적어도 ln 1000 ≈ 7 벌어진다. 문턱은 그 사이에 둔다.
    private static final double NEAR_MLE = 1e-5;
    private static final double NEARER_MLE = 1e-8;
    private static final double SEPARATION_DRIFT = 2.0;

    record Fit(double[] estimate, double[] stdError) {
    }

    private LogisticFit() {
    }

    /**
     * @param x 행마다 [1, x1, …, xk] — 열 0 은 절편 1
     * @param y 0 또는 1
     * @throws AssemblyFunctionRefusal 결과를 완전히 가르는 계수 방향이 있거나, 수렴하지 않거나, 정보행렬이 풀리지 않을 때
     */
    static Fit fit(double[][] x, int[] y) {
        // 벌점이 정보행렬을 늘 양의 정부호로 만들어 Cholesky 가 종속을 못 잡는다 — 벌점 전의 설계행렬에서 먼저 본다.
        if (!Linalg.hasFullColumnRank(x)) {
            throw declined("SINGULAR", "x are linearly dependent (a constant column, or one column "
                    + "made from others) — drop the redundant x");
        }
        int n = x.length;
        int p = x[0].length;
        // 수렴 문턱과 벌점은 계수의 절대 크기로 잰다 — x 의 단위가 결과를 바꾸지 않게 표준화해 적합하고 되돌린다.
        double[] mean = new double[p];
        double[] sd = new double[p];
        for (int j = 1; j < p; j++) {
            for (int i = 0; i < n; i++) {
                mean[j] += x[i][j] / n;
            }
            for (int i = 0; i < n; i++) {
                sd[j] = Math.hypot(sd[j], x[i][j] - mean[j]);
            }
            sd[j] /= Math.sqrt(n);
        }
        double[][] z = new double[n][p];
        for (int i = 0; i < n; i++) {
            z[i][0] = 1;
            for (int j = 1; j < p; j++) {
                z[i][j] = (x[i][j] - mean[j]) / sd[j];
            }
        }
        Newton tight = newton(z, y, NEARER_MLE);
        Newton loose = newton(z, y, NEAR_MLE);
        for (double[] row : z) {
            if (Math.abs(eta(tight.beta, row) - eta(loose.beta, row)) > SEPARATION_DRIFT) {
                throw declined("SEPARATION", "a combination of x separates y completely, so its coefficients run to "
                        + "infinity — drop or merge the x that splits y, or fit on rows where it does not");
            }
        }
        double[] estimate = new double[p];
        double[] se = new double[p];
        // 원래 단위의 절편 = 표준화 절편 − Σ 계수·평균/표준편차. 그 분산에는 계수들과의 공분산도 든다.
        double[] toIntercept = new double[p];
        toIntercept[0] = 1;
        for (int j = 1; j < p; j++) {
            estimate[j] = tight.beta[j] / sd[j];
            se[j] = Math.sqrt(tight.covariance[j][j]) / sd[j];
            toIntercept[j] = -mean[j] / sd[j];
        }
        estimate[0] = eta(tight.beta, toIntercept);
        double interceptVariance = 0;
        for (int a = 0; a < p; a++) {
            interceptVariance += toIntercept[a] * eta(tight.covariance[a], toIntercept);
        }
        se[0] = Math.sqrt(interceptVariance);
        return new Fit(estimate, se);
    }

    private record Newton(double[] beta, double[][] covariance) {
    }

    private static Newton newton(double[][] x, int[] y, double lambda) {
        int n = y.length;
        int p = x[0].length;
        double[] beta = new double[p];
        double events = 0;
        for (int v : y) {
            events += v;
        }
        beta[0] = Math.log(events / (n - events));
        double current = logLik(x, y, beta, lambda);
        for (int iter = 1; iter <= MAX_ITER; iter++) {
            double[][] h = new double[p][p];
            double[] g = new double[p];
            for (int j = 1; j < p; j++) {
                h[j][j] = lambda;
                g[j] = -lambda * beta[j];
            }
            for (int i = 0; i < n; i++) {
                double mu = sigmoid(eta(beta, x[i]));
                double w = mu * (1 - mu);
                double r = y[i] - mu;
                for (int a = 0; a < p; a++) {
                    g[a] += x[i][a] * r;
                    for (int b = 0; b <= a; b++) {
                        h[a][b] += w * x[i][a] * x[i][b];
                    }
                }
            }
            for (int a = 0; a < p; a++) {
                for (int b = a + 1; b < p; b++) {
                    h[a][b] = h[b][a];
                }
            }
            double[][] chol = Linalg.cholesky(h);
            if (chol == null) {
                throw declined("SINGULAR", "x are linearly dependent (a constant column, or one column "
                        + "made from others) — drop the redundant x");
            }
            double[] delta = Linalg.solve(chol, g);
            double step = 1;
            double[] next = new double[p];
            double nextLik = Double.NEGATIVE_INFINITY;
            for (int halving = 0; halving < 30; halving++) {
                for (int j = 0; j < p; j++) {
                    next[j] = beta[j] + step * delta[j];
                }
                nextLik = logLik(x, y, next, lambda);
                if (nextLik >= current - 1e-12) {
                    break;
                }
                step /= 2;
            }
            double moved = 0;
            for (int j = 0; j < p; j++) {
                moved = Math.max(moved, Math.abs(next[j] - beta[j]));
            }
            beta = next.clone();
            current = nextLik;
            if (moved < TOL) {
                return new Newton(beta, Linalg.inverse(chol));
            }
        }
        throw declined("NOT_CONVERGED", "the fit did not converge in " + MAX_ITER + " iterations");
    }

    private static double eta(double[] beta, double[] row) {
        double s = 0;
        for (int j = 0; j < row.length; j++) {
            s += beta[j] * row[j];
        }
        return s;
    }

    private static double sigmoid(double z) {
        return z >= 0 ? 1 / (1 + Math.exp(-z)) : Math.exp(z) / (1 + Math.exp(z));
    }

    private static double logLik(double[][] x, int[] y, double[] beta, double lambda) {
        double ll = 0;
        for (int i = 0; i < y.length; i++) {
            double e = eta(beta, x[i]);
            // log(1 + e^eta) 를 넘치지 않게
            double log1pExp = e > 0 ? e + Math.log1p(Math.exp(-e)) : Math.log1p(Math.exp(e));
            ll += y[i] * e - log1pExp;
        }
        for (int j = 1; j < beta.length; j++) {
            ll -= lambda / 2 * beta[j] * beta[j];
        }
        return ll;
    }

    private static AssemblyFunctionRefusal declined(String reason, String message) {
        return new AssemblyFunctionRefusal(AssemblyFunctionRefusal.DECLINED,
                AssemblyFunctionCall.LOGISTIC_FIT + " declined (" + reason + "): " + message);
    }
}
