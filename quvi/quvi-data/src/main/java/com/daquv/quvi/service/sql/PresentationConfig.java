package com.daquv.quvi.service.sql;

import lombok.Builder;
import lombok.Getter;

/**
 * ExecuteSql 응답이 SQL 결과를 보이는 규칙(표본 크기 / page 예산)을 모은 단일 설정.
 *
 * <p>⛔ 표시 규칙 숫자(5, 10 등)를 코드 본문에 박지 말 것 — 값은 여기서만 나온다.
 * 렌더 판정은 {@link ResultPresentation} 이 하고, {@code ExecuteSqlHandler} 는 표본 크기만
 * 미리 읽어 스트리밍 sink 에 넘긴다(렌더 전에 크기를 알아야 하는 자리).
 */
@Getter
@Builder(toBuilder = true)
public class PresentationConfig {

    /** 앞 n + 뒤 n 이라 실제 표시는 2n 행. */
    private final int sampleSize;
    /** ExecuteSql 응답 한 page 의 글자 예산 — 이만큼에 드는 행을 싣는다(최소 한 행). 0 이하면 {@code 2×sampleSize} 행. */
    private final int fullViewMaxChars;
    /**
     * 이번 turn 의 대화가 쓸 수 있는 입력(글자) — 모델 입력창에서 답을 쓸 몫과 system prompt·도구 정의를 뺀 크기.
     * null 이면 모른다(창을 못 풀었거나 maxTokens 가 창 이상) — 그때 page 는 {@link #fullViewMaxChars} 만 따른다.
     */
    private final Integer pageInputChars;
    /** page 예산이 남은 입력에 맞춰 줄어든 사본인가 — 그러면 예산을 넘는 첫 행도 싣지 않는다. */
    private final boolean pageClampedByInput;

    /**
     * ExecuteSql 한 page 의 기본 글자 수 — 노드 설정이 비어 있을 때. 행을 읽어야 풀리는 질문에서 10행 page 는
     * 반복 상한을 page 넘기기에 써 버려 100행 읽기를 끝내지 못했고, 8,000자는 모든 질문을 풀었다.
     */
    public static final int DEFAULT_PAGE_CHARS = 8_000;
    /**
     * 그 모델의 관측 비율({@code ModelTokenCalibration})이 아직 없을 때 토큰 1개를 몇 자로 보나. 한글·숫자 JSON
     * 결과를 Qwen3 토크나이저로 잰 값이 1.41자였다. o200k 로는 2.1~2.4자가 나오지만, 작게 잡을수록
     * 남은 입력을 적게 보므로 아래쪽을 쓴다.
     */
    public static final double PAGE_CHARS_PER_TOKEN = 1.4;
    /**
     * 쓸 수 있는 입력 중 page 가 차지해도 되는 비율 — 나머지는 여유로 남긴다. 콘솔 agent 압축 임계
     * ({@code quvi.quvibot.compact-ratio})와 같은 0.9 다. 끝까지 쓰면 입력창이 차 답을 쓸 자리가 없어진다.
     */
    public static final double DEFAULT_PAGE_INPUT_RATIO = 0.9;

    /** 기본 표시 규칙 — 표본 앞 5 + 뒤 5. */
    public static final PresentationConfig PRODUCTION = PresentationConfig.builder()
            .sampleSize(5)
            .build();

    /** ExecuteSql 응답의 기본 양식 — PRODUCTION 에 기본 page 예산을 얹은 것. */
    public static final PresentationConfig EXEC_SQL = PRODUCTION.toBuilder()
            .fullViewMaxChars(DEFAULT_PAGE_CHARS)
            .build();

    /**
     * 이번 turn 의 대화가 쓸 수 있는 입력(글자) — {@code (창 − maxTokens) × ratio × charsPerToken − fixedChars}.
     * {@code fixedChars} 는 매 호출 함께 가는 system prompt·도구 정의의 글자 수다. 창을 모르거나 답을 쓸 몫이
     * 창 이상이면 null.
     *
     * @param charsPerToken 토큰 1개의 글자 수 — 그 모델의 관측값, 없으면 {@link #PAGE_CHARS_PER_TOKEN}
     */
    public static Integer pageInputChars(Integer windowTokens, int maxTokens, int fixedChars, double ratio,
                                         double charsPerToken) {
        if (windowTokens == null) {
            return null;
        }
        int usableTokens = windowTokens - Math.max(0, maxTokens);
        if (usableTokens <= 0) {
            return null;
        }
        return Math.max(0, (int) (usableTokens * ratio * charsPerToken) - Math.max(0, fixedChars));
    }

    /** 대화가 쓸 수 있는 입력을 얹은 사본. */
    public PresentationConfig withPageInput(Integer inputChars) {
        return toBuilder().pageInputChars(inputChars).build();
    }

    /**
     * 대화가 이미 {@code usedChars} 를 썼을 때의 page 양식 — 남은 입력이 page 예산보다 작으면 거기까지로 줄인다.
     * 응답은 turn 동안 대화에 쌓이므로, 이 천장은 매 page 를 만들 때 그 순간의 대화로 다시 잰다.
     */
    public PresentationConfig forUsedChars(long usedChars) {
        if (pageInputChars == null || fullViewMaxChars <= 0) {
            return this;
        }
        long remaining = pageInputChars - Math.max(0, usedChars);
        if (remaining >= fullViewMaxChars) {
            return this;
        }
        return toBuilder().fullViewMaxChars((int) Math.max(1, remaining)).pageClampedByInput(true).build();
    }
}
