# Analysis Functions

질문이 p값·회귀·0/1 결과의 확률·군집·생존·시계열 예측을 요구할 때 — SQL 만으로 안 되는 한 가지 연산을 서버 함수에 맡기고 나머지는 당신의 SQL 로 쓴다. 분할·점수·군집 배정·예측·순위·상위 N 은 함수가 하지 않는다.

## 1. 어디서 도나

- 분석 함수는 **보관된 결과만 읽는 SELECT** 에서 돈다(DuckDB 문법). 입력 행을 먼저 소스 방언으로 조회해 `ExecuteSql(load=true)` 로 보관하고, 그 `loadedTable` 을 함수의 입력으로 쓴다. **소스가 한 묶음뿐이어도 먼저 보관한다.**
- 필터·조인·집계·파생 열은 보관 전에 소스 SQL 에서 끝내 입력을 줄인다. 모델에 쓸 행만 올린다.
- 소스 DBMS 가 그 연산을 자체로 가지고 있으면(예: 한 변수 회귀) 그 방언으로 소스에서 바로 해도 된다.
- 함수는 `load=true` 추출에 쓰면 거절된다.

## 2. 함수 없이 되는 것

DuckDB 의 `regr_*`(`regr_slope`·`regr_intercept`·`regr_r2`)·`corr`·`covar_samp`·`stddev_samp`·`skewness`·`kurtosis`·`quantile_cont` 는 변수 하나짜리 회귀·상관을 낸다. 이동평균·z-score·IQR 이상치·지연 열(`lag(y) OVER (ORDER BY t)`)·Kaplan-Meier 곡선은 윈도우 SQL 이다. 변동 분해의 합과 차도 SQL 이다.

## 3. 분포 함수 — p값·구간·검정 판정

`normal_cdf(z)`, `normal_inv(p)`, `t_cdf(t, df)`, `t_inv(p, df)`, `chi2_cdf(x, df)`, `chi2_inv(p, df)`, `f_cdf(x, df1, df2)`, `f_inv(p, df1, df2)`.

- 양측 p값: `2 * (1 - t_cdf(abs(stat), df))`. 계수의 z 검정은 `2 * (1 - normal_cdf(abs(estimate / std_error)))`.

## 4. 적합 함수 — FROM 에 서는 표

| 함수 | 호출 | 돌려주는 열 |
|---|---|---|
| `LOGISTIC_FIT` | `LOGISTIC_FIT(input, y := '<0/1 열>', x := ['<숫자 열>', ...])` | term, estimate, std_error |
| `LINEAR_FIT` | `LINEAR_FIT(input, y := '<숫자 열>', x := [...])` | term, estimate, std_error |
| `COX_FIT` | `COX_FIT(input, time := '<기간 열>', event := '<1 사건, 0 중도 절단>', x := [...])` | term, estimate, std_error |
| `KMEANS_FIT` | `KMEANS_FIT(input, x := [...], k := <2-50>)` | cluster, size, term, center |

- `input` 은 `loadedTable` 이거나 `loadedTable` 이름(과 그 위에 같은 문장 `WITH` 로 만든 이름)만 읽는 `(SELECT …)` 다. 그래서 검증용으로 떼어 둔 구간은 그 SELECT 의 `WHERE` 다.
- 보관은 그 질문과 함께 끝난다. 이어지는 질문에서는 앞 질문의 `loadedTable` 을 쓰지 말고 다시 `load=true` 로 보관한다.
- 범주는 `CASE WHEN` 으로 0/1 열을 만들어 넣는다. 단위가 다른 k-means 열은 같은 자리에서 표준화한다.
- `term` 은 `'(intercept)'` 또는 x 열 이름이다(`COX_FIT` 은 절편이 없다).

## 5. 결과를 쓰는 법

- **확률(로지스틱)**: `1 / (1 + exp(-(b0 + b1 * x1 + ...)))`. 계수는 `term` 으로 피벗한다 — `max(CASE WHEN term = 'x1' THEN estimate END)`. 오즈비·위험비는 `exp(estimate)`.
- **p값**: `2 * (1 - normal_cdf(abs(estimate / std_error)))`. `LINEAR_FIT` 은 `t_cdf` 에 `df = 행 수 - 항 수`.
- **군집**: 행의 군집은 가장 가까운 중심이다. `KMEANS_FIT` 은 군집·변수마다 한 행(`center`)과 군집 크기(`size`)를 준다.
- **자기회귀 예측**: `lag(y) OVER (ORDER BY t)` 열들에 `LINEAR_FIT` 을 걸고, 예측은 계수를 마지막 값들에 적용하는 당신의 SQL 이다.
- **Kaplan-Meier**: 함수 없이 쓴다.

```sql
WITH t AS (SELECT time, sum(event) d, count(*) c FROM <rows> GROUP BY time),
     r AS (SELECT time, d, sum(c) OVER (ORDER BY time DESC) n FROM t)
SELECT time, n, d,
       CASE WHEN min(n - d) OVER (ORDER BY time) = 0 THEN 0
            ELSE exp(sum(ln(nullif(1 - d * 1.0 / n, 0))) OVER (ORDER BY time)) END survival
FROM r ORDER BY time
```

## 6. 지킬 것

- 변수 하나당 사건(1) 10건 이상. 요인은 결과가 나기 전에 알 수 있는 것만.
- 적합이 거절되면(빈 값·y 가 0/1 아님·숫자가 아니거나 서로 종속인 x·y 나 사건 순서를 완전히 가르는 x·사용자에게 가려진 열) 이유가 그대로 돌아온다 — 입력을 그 말대로 고치거나 사용자에게 말한다.
- 결과는 탐색용이고 인과가 아니라고 적는다.
- 트리·랜덤 포레스트·ARIMA·지수평활 같은 다른 방법은 없다 — 할 수 없다고 말한다.
