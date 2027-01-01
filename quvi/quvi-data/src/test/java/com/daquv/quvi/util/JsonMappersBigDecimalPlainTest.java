package com.daquv.quvi.util;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-09-22, ERP(Oracle) 배포의 {@code Nl2sql} 결과에 매출액이 {@code 1.141767005E+10}
 * 으로 나갔다. Oracle NUMBER 는 뒤에 0 이 붙은 값을 scale<0 {@link BigDecimal} 로 돌려주고 Jackson 기본
 * 직렬화는 {@code toString()}(지수 표기)을 쓴다. 프로젝트 mapper 는 자릿수 그대로 낸다.
 */
class JsonMappersBigDecimalPlainTest {

    @Test
    void negativeScaleBigDecimal_isWrittenAsPlainDigits() throws Exception {
        BigDecimal oracleNumber = new BigDecimal("1.141767005E+10"); // scale -1, 값 11417670050
        assertThat(oracleNumber.scale()).isNegative();
        String json = JsonMappers.DEFAULT.writeValueAsString(Map.of("매출액", oracleNumber));
        assertThat(json).isEqualTo("{\"매출액\":11417670050}");
    }
}
