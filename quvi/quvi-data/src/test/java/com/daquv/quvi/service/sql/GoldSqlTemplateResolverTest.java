package com.daquv.quvi.service.sql;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — gold SQL 날짜 템플릿 변수의
 *          정량 invariant 를 executable 로 잠금:
 *          (1) {{...}} 표현식은 base expr 산술·함수 변환·ym 포맷을 정확한 날짜/포맷으로 치환한다,
 *          (2) 기본 포맷은 yyyyMMdd(8자리), ym(...) 만 yyyyMM(6자리)이다,
 *          (3) 미지원/malformed 토큰과 토큰 없는 SQL 은 불변(원본 보존),
 *          (4) legacy 단일 브레이스 {today}/{today_dash} 는 호환 alias 로 계속 동작한다,
 *          (5) 순수 함수 — 같은 (sql, today) 입력은 같은 출력(부작용 없음).
 *          gold 와 agent 가 같은 "오늘"을 보도록 보장하는 contract — 회귀 시 gold/pred 가
 *          서로 다른 날짜로 실행돼 false-fail 이 발생한다.
 *          (CLAUDE.md `Testing > Test purpose`)
 *
 * Rule: SE-I44
 */
public class GoldSqlTemplateResolverTest {

    /** 2026-06-22 는 월요일 — week_start/end 검증의 기준. */
    private static final LocalDate FIXED = LocalDate.of(2026, 6, 22);

    private static String resolve(String sql) {
        return GoldSqlTemplateResolver.resolve(sql, FIXED);
    }

    // ── base expr 산술 ────────────────────────────────────────────────

    @Test
    void today_기본_yyyyMMdd() {
        assertThat(resolve("dt <= '{{today}}'")).isEqualTo("dt <= '20260622'");
    }

    @Test
    void today_일_산술() {
        assertThat(resolve("'{{today - 7}}'")).isEqualTo("'20260615'");
        assertThat(resolve("'{{today - 7d}}'")).isEqualTo("'20260615'");
        assertThat(resolve("'{{today + 1}}'")).isEqualTo("'20260623'");
    }

    @Test
    void today_주월년_산술() {
        assertThat(resolve("'{{today - 1w}}'")).isEqualTo("'20260615'");
        assertThat(resolve("'{{today - 1m}}'")).isEqualTo("'20260522'");
        assertThat(resolve("'{{today - 1y}}'")).isEqualTo("'20250622'");
    }

    // ── 함수 변환 ─────────────────────────────────────────────────────

    @Test
    void month_경계() {
        assertThat(resolve("'{{month_start(today)}}'")).isEqualTo("'20260601'");
        assertThat(resolve("'{{month_end(today)}}'")).isEqualTo("'20260630'");
    }

    @Test
    void year_경계() {
        assertThat(resolve("'{{year_start(today)}}'")).isEqualTo("'20260101'");
        assertThat(resolve("'{{year_end(today - 1y)}}'")).isEqualTo("'20251231'");
    }

    @Test
    void week_경계_월요일_일요일() {
        assertThat(resolve("'{{week_start(today)}}'")).isEqualTo("'20260622'");
        assertThat(resolve("'{{week_end(today)}}'")).isEqualTo("'20260628'");
    }

    @Test
    void half_상하반기() {
        assertThat(resolve("'{{half_start(today, 1)}}'")).isEqualTo("'20260101'");
        assertThat(resolve("'{{half_start(today, 2)}}'")).isEqualTo("'20260701'");
        assertThat(resolve("'{{half_end(today, 1)}}'")).isEqualTo("'20260630'");
        assertThat(resolve("'{{half_end(today, 2)}}'")).isEqualTo("'20261231'");
    }

    @Test
    void month_first_last_특정년월() {
        assertThat(resolve("'{{month_first(0, 6)}}'")).isEqualTo("'20260601'");
        assertThat(resolve("'{{month_first(-1, 12)}}'")).isEqualTo("'20251201'");
        assertThat(resolve("'{{month_last(0, 2)}}'")).isEqualTo("'20260228'"); // 2026 비윤년
        assertThat(resolve("'{{month_last(-1, 12)}}'")).isEqualTo("'20251231'");
    }

    @Test
    void 중첩_함수와_산술() {
        assertThat(resolve("'{{month_start(today - 1m)}}'")).isEqualTo("'20260501'");
    }

    // ── ym 포맷 변환 ──────────────────────────────────────────────────

    @Test
    void ym_yyyyMM() {
        assertThat(resolve("'{{ym(today)}}'")).isEqualTo("'202606'");
    }

    @Test
    void ym_중첩() {
        assertThat(resolve("'{{ym(month_start(today - 1m))}}'")).isEqualTo("'202605'");
    }

    // ── 보존 / malformed ─────────────────────────────────────────────

    @Test
    void 미지원_함수는_원본_보존() {
        assertThat(resolve("SELECT '{{bogus(today)}}'")).isEqualTo("SELECT '{{bogus(today)}}'");
    }

    @Test
    void malformed_토큰은_원본_보존() {
        assertThat(resolve("'{{month_start()}}'")).isEqualTo("'{{month_start()}}'");
        assertThat(resolve("'{{today - }}'")).isEqualTo("'{{today - }}'");
        assertThat(resolve("'{{half_start(today, 3)}}'")).isEqualTo("'{{half_start(today, 3)}}'");
    }

    @Test
    void 토큰_없는_SQL은_불변() {
        String sql = "SELECT * FROM t WHERE dt <= '20260619'";
        assertThat(resolve(sql)).isEqualTo(sql);
    }

    @Test
    void 여러_토큰_혼용() {
        assertThat(resolve("a >= '{{month_start(today)}}' AND a <= '{{today}}'"))
                .isEqualTo("a >= '20260601' AND a <= '20260622'");
    }

    // ── legacy 단일 브레이스 alias ────────────────────────────────────

    @Test
    void legacy_today_치환() {
        assertThat(resolve("dt <= '{today}'")).isEqualTo("dt <= '20260622'");
    }

    @Test
    void legacy_todayDash_치환() {
        assertThat(resolve("dt <= '{today_dash}'")).isEqualTo("dt <= '2026-06-22'");
    }

    @Test
    void legacy와_표현식_혼용() {
        assertThat(resolve("a = '{today}' AND b = '{{today - 1}}'"))
                .isEqualTo("a = '20260622' AND b = '20260621'");
    }

    // ── null / blank / 순수성 ────────────────────────────────────────

    @Test
    void null_blank_입력은_그대로() {
        assertThat(GoldSqlTemplateResolver.resolve(null, FIXED)).isNull();
        assertThat(GoldSqlTemplateResolver.resolve("", FIXED)).isEmpty();
        assertThat(GoldSqlTemplateResolver.resolve("   ", FIXED)).isEqualTo("   ");
    }

    @Test
    void 순수함수_동일입력_동일출력() {
        String sql = "WHERE dt = '{{today}}' AND m = '{{ym(today)}}'";
        assertThat(resolve(sql)).isEqualTo(resolve(sql));
    }
}
