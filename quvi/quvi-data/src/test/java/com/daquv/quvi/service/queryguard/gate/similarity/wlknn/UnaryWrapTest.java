package com.daquv.quvi.service.queryguard.gate.similarity.wlknn;

import com.daquv.quvi.service.queryguard.gate.similarity.fingerprint.WlFingerprint;
import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 빠른 증거를 침묵시키는 단항 {@code +} 감싸기 개수는 방언을 아는 파서가 읽은
 * 트리에서 나온다. 원문을 훑으면 리터럴 경계·주석·괄호 형태에 속아 진짜 감싸기를 놓치고, 그 질의는
 * 빠른 이웃을 증거로 삼아 조용히 통과한다.
 *
 * Rule: YJ-A7
 */
@DisplayName("단항 + 감싸기 — 파서가 읽은 트리에서 센다")
class UnaryWrapTest {

    private static final Dialect POSTGRES = Dialect.of("postgres");

    private static int unaryWraps(String sql) {
        return Breakers.countUnary(WlFingerprint.parse(sql, POSTGRES));
    }

    @Test
    @DisplayName("컬럼을 감싼 단항 + 는 괄호를 사이에 둬도 센다")
    void countsWrapsAroundColumns() {
        assertThat(unaryWraps("SELECT id FROM t WHERE +col = 1")).isEqualTo(1);
        assertThat(unaryWraps("SELECT id FROM t WHERE +(col) = 1")).isEqualTo(1);
        assertThat(unaryWraps("SELECT id FROM t WHERE +upper(col) = 'A' AND +t.b > 2")).isEqualTo(2);
    }

    @Test
    @DisplayName("덧셈·상수에 붙은 + 와 리터럴·주석 안의 +col 은 세지 않는다")
    void ignoresWhatIsNotAWrap() {
        assertThat(unaryWraps("SELECT a + b FROM t WHERE x + 1 = +2")).isZero();
        assertThat(unaryWraps("SELECT id FROM t WHERE a = '+col' -- AND +col = 1\n AND b = 1")).isZero();
    }

    @Test
    @DisplayName("백슬래시 이스케이프가 리터럴 경계를 옮겨도 그 뒤의 감싸기를 놓치지 않는다")
    void dialectEscapeDoesNotHideAWrap() {
        // E'x\'' 는 x' 한 글자짜리 리터럴이다. '' 만 이스케이프로 아는 정규식은 여기서 경계를 잘못 잡아
        // 뒤의 +col 을 다음 리터럴까지 한 덩어리로 삼켰다.
        assertThat(unaryWraps("SELECT id FROM t WHERE a = E'x\\'' AND +col = 1 AND b = 'y'"))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("단항 + 는 지문을 움직이지 않는다 — 보정된 임계가 그대로다")
    void unaryPlusLeavesTheFingerprintAlone() {
        assertThat(WlFingerprint.histogram(WlFingerprint.parse("SELECT id FROM t WHERE +col = 1", POSTGRES)))
                .isEqualTo(WlFingerprint.histogram(WlFingerprint.parse("SELECT id FROM t WHERE col = 1", POSTGRES)));
    }
}
