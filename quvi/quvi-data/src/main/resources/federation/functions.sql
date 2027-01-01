-- Functions the substrate's DuckDB 1.0 lacks and SQL cannot otherwise express: the regularized incomplete beta and
-- gamma functions, and the normal, t, chi-squared and F distribution functions and their inverses built on them.
-- Installed as macros on every substrate connection before external access is closed. quvi_* are helpers.
--
-- Methods: Numerical Recipes 3rd ed. — continued fractions by modified Lentz (betacf §6.4, gcf §6.2), series for the
-- lower gamma when x < a + 1, and invbetai/invgammp (closed-form start, then Halley steps). Above 200 degrees of
-- freedom t uses Hill's (1970) normal transform and its inverse the Cornish–Fisher expansion — the incomplete beta
-- needs O(sqrt(df)) iterations there and both agree with it to 1e-8.
-- A macro argument is substituted wherever it appears, so every macro binds its arguments once through a one-element
-- list_transform; without that an argument that is itself a macro call grows the expression exponentially.
CREATE OR REPLACE TEMP MACRO quvi_fp(v) AS CASE WHEN abs(v) < 1e-300 THEN 1e-300 ELSE v END;
CREATE OR REPLACE TEMP MACRO quvi_betacf(a, b, x) AS list_transform([{'a': a::DOUBLE, 'b': b::DOUBLE, 'x': x::DOUBLE}], p -> list_reduce(
    list_prepend(
        list_transform([1.0 / quvi_fp(1.0 - (p.a + p.b) * p.x / (p.a + 1.0))], d0 -> {'c': 1.0::DOUBLE, 'd': d0, 'h': d0})[1],
        list_transform(range(1, least(2000, 20 + ceil(4.0 * sqrt(greatest(p.a, p.b))))::BIGINT), m -> {'c': 0.0::DOUBLE, 'd': 0.0::DOUBLE, 'h': m::DOUBLE})),
    (s, e) -> list_transform([e.h * (p.b - e.h) * p.x / ((p.a - 1.0 + 2.0 * e.h) * (p.a + 2.0 * e.h))], aa1 ->
        list_transform([{'c': quvi_fp(1.0 + aa1 / s.c), 'd': 1.0 / quvi_fp(1.0 + aa1 * s.d)}], h1 ->
        list_transform([-(p.a + e.h) * (p.a + p.b + e.h) * p.x / ((p.a + 2.0 * e.h) * (p.a + 1.0 + 2.0 * e.h))], aa2 ->
        list_transform([{'c': quvi_fp(1.0 + aa2 / h1.c), 'd': 1.0 / quvi_fp(1.0 + aa2 * h1.d)}], h2 ->
            {'c': h2.c, 'd': h2.d, 'h': s.h * h1.d * h1.c * h2.d * h2.c})[1])[1])[1])[1]).h)[1];
CREATE OR REPLACE TEMP MACRO beta_inc(a, b, x) AS list_transform([{'a': a::DOUBLE, 'b': b::DOUBLE, 'x': x::DOUBLE}], p ->
    CASE WHEN p.a IS NULL OR p.b IS NULL OR p.x IS NULL THEN NULL
         WHEN p.a <= 0 OR p.b <= 0 OR p.x < 0 OR p.x > 1 OR isnan(p.x) THEN 'NaN'::DOUBLE
         WHEN p.x = 0 THEN 0.0 WHEN p.x = 1 THEN 1.0
         WHEN p.x < (p.a + 1.0) / (p.a + p.b + 2.0)
           THEN exp(lgamma(p.a + p.b) - lgamma(p.a) - lgamma(p.b) + p.a * ln(p.x) + p.b * ln(1.0 - p.x))
                * quvi_betacf(p.a, p.b, p.x) / p.a
         ELSE 1.0 - exp(lgamma(p.a + p.b) - lgamma(p.a) - lgamma(p.b) + p.a * ln(p.x) + p.b * ln(1.0 - p.x))
                * quvi_betacf(p.b, p.a, 1.0 - p.x) / p.b END)[1];
CREATE OR REPLACE TEMP MACRO quvi_gamma_q_cf(a, x) AS list_transform([{'a': a::DOUBLE, 'x': x::DOUBLE}], p -> list_reduce(
    list_prepend(
        {'c': 1e300::DOUBLE, 'd': 1.0 / (p.x + 1.0 - p.a), 'h': 1.0 / (p.x + 1.0 - p.a)},
        list_transform(range(1, least(2000, 20 + ceil(4.0 * sqrt(greatest(p.a, p.x))))::BIGINT), i -> {'c': 0.0::DOUBLE, 'd': 0.0::DOUBLE, 'h': i::DOUBLE})),
    (s, e) -> list_transform([{'an': -e.h * (e.h - p.a), 'b': p.x + 1.0 - p.a + 2.0 * e.h}], k ->
        list_transform([{'c': quvi_fp(k.b + k.an / s.c), 'd': 1.0 / quvi_fp(k.an * s.d + k.b)}], n ->
            {'c': n.c, 'd': n.d, 'h': s.h * n.d * n.c})[1])[1]).h * exp(-p.x + p.a * ln(p.x) - lgamma(p.a)))[1];
CREATE OR REPLACE TEMP MACRO quvi_gamma_p_series(a, x) AS list_transform([{'a': a::DOUBLE, 'x': x::DOUBLE}], p ->
    list_sum(list_transform(range(0, least(5000, 30 + ceil(p.x + 10.0 * sqrt(p.x + 1.0)))::BIGINT),
        n -> exp(-p.x + (p.a + n) * ln(p.x) - lgamma(p.a + n + 1.0)))))[1];
CREATE OR REPLACE TEMP MACRO quvi_gamma_q(a, x) AS list_transform([{'a': a::DOUBLE, 'x': x::DOUBLE}], p ->
    CASE WHEN p.a IS NULL OR p.x IS NULL THEN NULL
         WHEN p.a <= 0 OR p.x < 0 OR isnan(p.x) THEN 'NaN'::DOUBLE
         WHEN p.x = 0 THEN 1.0
         WHEN p.x < p.a + 1.0 THEN 1.0 - quvi_gamma_p_series(p.a, p.x)
         ELSE quvi_gamma_q_cf(p.a, p.x) END)[1];
CREATE OR REPLACE TEMP MACRO gamma_inc(a, x) AS list_transform([{'a': a::DOUBLE, 'x': x::DOUBLE}], p ->
    CASE WHEN p.a > 0 AND p.x > 0 AND p.x < p.a + 1.0 THEN quvi_gamma_p_series(p.a, p.x) ELSE 1.0 - quvi_gamma_q(p.a, p.x) END)[1];

CREATE OR REPLACE TEMP MACRO normal_cdf(x) AS list_transform([x::DOUBLE], v ->
    CASE WHEN v >= 0 THEN 1.0 - 0.5 * quvi_gamma_q(0.5, v * v / 2.0) ELSE 0.5 * quvi_gamma_q(0.5, v * v / 2.0) END)[1];
CREATE OR REPLACE TEMP MACRO t_cdf(t, df) AS list_transform([{'t': t::DOUBLE, 'df': df::DOUBLE}], p ->
    CASE WHEN p.df IS NULL OR p.t IS NULL THEN NULL WHEN p.df <= 0 OR isnan(p.t) THEN 'NaN'::DOUBLE
         WHEN p.df > 200 THEN list_transform([(p.df - 0.5) * ln(1.0 + p.t * p.t / p.df)], y ->
              normal_cdf((CASE WHEN p.t < 0 THEN -1.0 ELSE 1.0 END)
                  * (((((-0.4 * y - 3.3) * y - 24.0) * y - 85.5) / (0.8 * y * y + 100.0 + 48.0 * (p.df - 0.5) * (p.df - 0.5)) + y + 3.0)
                     / (48.0 * (p.df - 0.5) * (p.df - 0.5)) + 1.0) * sqrt(y)))[1]
         WHEN p.t >= 0 THEN 1.0 - 0.5 * beta_inc(p.df / 2.0, 0.5, p.df / (p.df + p.t * p.t))
         ELSE 0.5 * beta_inc(p.df / 2.0, 0.5, p.df / (p.df + p.t * p.t)) END)[1];
CREATE OR REPLACE TEMP MACRO chi2_cdf(x, df) AS list_transform([{'x': x::DOUBLE, 'df': df::DOUBLE}], p ->
    CASE WHEN p.x IS NULL OR p.df IS NULL THEN NULL WHEN p.df <= 0 THEN 'NaN'::DOUBLE WHEN p.x <= 0 THEN 0.0
         ELSE gamma_inc(p.df / 2.0, p.x / 2.0) END)[1];
CREATE OR REPLACE TEMP MACRO f_cdf(x, df1, df2) AS list_transform([{'x': x::DOUBLE, 'd1': df1::DOUBLE, 'd2': df2::DOUBLE}], p ->
    CASE WHEN p.x IS NULL OR p.d1 IS NULL OR p.d2 IS NULL THEN NULL WHEN p.d1 <= 0 OR p.d2 <= 0 THEN 'NaN'::DOUBLE
         WHEN p.x <= 0 THEN 0.0
         ELSE beta_inc(p.d1 / 2.0, p.d2 / 2.0, p.d1 * p.x / (p.d1 * p.x + p.d2)) END)[1];

CREATE OR REPLACE TEMP MACRO beta_inc_inv(a, b, q) AS list_transform([{'a': a::DOUBLE, 'b': b::DOUBLE, 'q': q::DOUBLE}], p ->
    CASE WHEN p.a IS NULL OR p.b IS NULL OR p.q IS NULL THEN NULL
         WHEN p.a <= 0 OR p.b <= 0 OR p.q < 0 OR p.q > 1 OR isnan(p.q) THEN 'NaN'::DOUBLE
         WHEN p.q = 0 THEN 0.0 WHEN p.q = 1 THEN 1.0
         ELSE list_reduce(
            list_prepend(
                CASE WHEN p.a >= 1 AND p.b >= 1 THEN
                    list_transform([sqrt(-2.0 * ln(least(p.q, 1.0 - p.q)))], t ->
                    list_transform([(CASE WHEN p.q < 0.5 THEN -1.0 ELSE 1.0 END)
                                    * ((2.30753 + t * 0.27061) / (1.0 + t * (0.99229 + t * 0.04481)) - t)], z ->
                    list_transform([{'al': (z * z - 3.0) / 6.0, 'h': 2.0 / (1.0 / (2.0 * p.a - 1.0) + 1.0 / (2.0 * p.b - 1.0))}], k ->
                        p.a / (p.a + p.b * exp(2.0 * ((z * sqrt(k.al + k.h) / k.h)
                            - (1.0 / (2.0 * p.b - 1.0) - 1.0 / (2.0 * p.a - 1.0)) * (k.al + 5.0 / 6.0 - 2.0 / (3.0 * k.h))))))[1])[1])[1]
                ELSE list_transform([{'t': exp(p.a * ln(p.a / (p.a + p.b))) / p.a, 'u': exp(p.b * ln(p.b / (p.a + p.b))) / p.b}], k ->
                    CASE WHEN p.q < k.t / (k.t + k.u) THEN pow(p.a * (k.t + k.u) * p.q, 1.0 / p.a)
                         ELSE 1.0 - pow(p.b * (k.t + k.u) * (1.0 - p.q), 1.0 / p.b) END)[1] END,
                list_transform(range(0, 6), _ -> 0.0::DOUBLE)),
            (x, _) -> CASE WHEN x <= 0 OR x >= 1 THEN x ELSE
                list_transform([exp((p.a - 1.0) * ln(x) + (p.b - 1.0) * ln(1.0 - x) - lgamma(p.a) - lgamma(p.b) + lgamma(p.a + p.b))], t ->
                list_transform([(beta_inc(p.a, p.b, x) - p.q) / t], u ->
                list_transform([u / (1.0 - 0.5 * least(1.0, u * ((p.a - 1.0) / x - (p.b - 1.0) / (1.0 - x))))], st ->
                    CASE WHEN x - st <= 0 THEN 0.5 * x WHEN x - st >= 1 THEN 0.5 * (x + 1.0) ELSE x - st END)[1])[1])[1] END) END)[1];
CREATE OR REPLACE TEMP MACRO gamma_inc_inv(a, q) AS list_transform([{'a': a::DOUBLE, 'q': q::DOUBLE}], p ->
    CASE WHEN p.a IS NULL OR p.q IS NULL THEN NULL
         WHEN p.a <= 0 OR p.q < 0 OR p.q > 1 OR isnan(p.q) THEN 'NaN'::DOUBLE
         WHEN p.q = 0 THEN 0.0 WHEN p.q = 1 THEN 'Infinity'::DOUBLE
         ELSE list_reduce(
            list_prepend(
                CASE WHEN p.a > 1 THEN
                    list_transform([sqrt(-2.0 * ln(least(p.q, 1.0 - p.q)))], t ->
                    list_transform([(CASE WHEN p.q < 0.5 THEN -1.0 ELSE 1.0 END)
                                    * ((2.30753 + t * 0.27061) / (1.0 + t * (0.99229 + t * 0.04481)) - t)], z ->
                        greatest(1e-3, p.a * pow(1.0 - 1.0 / (9.0 * p.a) - z / (3.0 * sqrt(p.a)), 3)))[1])[1]
                ELSE list_transform([1.0 - p.a * (0.253 + p.a * 0.12)], t ->
                    CASE WHEN p.q < t THEN pow(p.q / t, 1.0 / p.a) ELSE 1.0 - ln(1.0 - (p.q - t) / (1.0 - t)) END)[1] END,
                list_transform(range(0, 8), _ -> 0.0::DOUBLE)),
            (x, _) -> CASE WHEN x <= 0 THEN 0.0 ELSE
                list_transform([exp(-x + (p.a - 1.0) * ln(x) - lgamma(p.a))], t ->
                list_transform([(CASE WHEN p.q < 0.5 THEN gamma_inc(p.a, x) - p.q ELSE (1.0 - p.q) - quvi_gamma_q(p.a, x) END) / t], u ->
                list_transform([u / (1.0 - 0.5 * least(1.0, u * ((p.a - 1.0) / x - 1.0)))], st ->
                    CASE WHEN x - st <= 0 THEN 0.5 * x ELSE x - st END)[1])[1])[1] END) END)[1];

CREATE OR REPLACE TEMP MACRO normal_inv(q) AS list_transform([q::DOUBLE], v ->
    CASE WHEN v IS NULL THEN NULL WHEN v < 0 OR v > 1 OR isnan(v) THEN 'NaN'::DOUBLE
         WHEN v = 0 THEN '-Infinity'::DOUBLE WHEN v = 1 THEN 'Infinity'::DOUBLE WHEN v = 0.5 THEN 0.0
         ELSE (CASE WHEN v < 0.5 THEN -1.0 ELSE 1.0 END) * sqrt(2.0 * gamma_inc_inv(0.5, abs(2.0 * v - 1.0))) END)[1];
CREATE OR REPLACE TEMP MACRO t_inv(q, df) AS list_transform([{'q': q::DOUBLE, 'df': df::DOUBLE}], p ->
    CASE WHEN p.q IS NULL OR p.df IS NULL THEN NULL WHEN p.df <= 0 OR p.q < 0 OR p.q > 1 OR isnan(p.q) THEN 'NaN'::DOUBLE
         WHEN p.q = 0 THEN '-Infinity'::DOUBLE WHEN p.q = 1 THEN 'Infinity'::DOUBLE WHEN p.q = 0.5 THEN 0.0
         WHEN p.df > 200 THEN list_transform([normal_inv(p.q)], z ->
              z + (z ^ 3 + z) / 4.0 / p.df + (5.0 * z ^ 5 + 16.0 * z ^ 3 + 3.0 * z) / 96.0 / p.df ^ 2
                + (3.0 * z ^ 7 + 19.0 * z ^ 5 + 17.0 * z ^ 3 - 15.0 * z) / 384.0 / p.df ^ 3
                + (79.0 * z ^ 9 + 776.0 * z ^ 7 + 1482.0 * z ^ 5 - 1920.0 * z ^ 3 - 945.0 * z) / 92160.0 / p.df ^ 4)[1]
         ELSE list_transform([beta_inc_inv(p.df / 2.0, 0.5, 2.0 * least(p.q, 1.0 - p.q))], x ->
              (CASE WHEN p.q < 0.5 THEN -1.0 ELSE 1.0 END) * sqrt(p.df * (1.0 - x) / x))[1] END)[1];
CREATE OR REPLACE TEMP MACRO chi2_inv(q, df) AS list_transform([{'q': q::DOUBLE, 'df': df::DOUBLE}], p ->
    CASE WHEN p.q IS NULL OR p.df IS NULL THEN NULL WHEN p.df <= 0 THEN 'NaN'::DOUBLE
         ELSE 2.0 * gamma_inc_inv(p.df / 2.0, p.q) END)[1];
CREATE OR REPLACE TEMP MACRO f_inv(q, df1, df2) AS list_transform([{'q': q::DOUBLE, 'd1': df1::DOUBLE, 'd2': df2::DOUBLE}], p ->
    CASE WHEN p.q IS NULL OR p.d1 IS NULL OR p.d2 IS NULL THEN NULL WHEN p.d1 <= 0 OR p.d2 <= 0 THEN 'NaN'::DOUBLE
         WHEN p.q = 1 THEN 'Infinity'::DOUBLE
         ELSE list_transform([beta_inc_inv(p.d1 / 2.0, p.d2 / 2.0, p.q)], x -> p.d2 * x / (p.d1 * (1.0 - x)))[1] END)[1];
