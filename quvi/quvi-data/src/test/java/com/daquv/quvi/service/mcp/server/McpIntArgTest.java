package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigInteger;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.mcp.server.McpToolSupport.IntArg;

/**
 * Purpose: refactor-safety — MCP tool 의 정수 인자는 int 와 정확히 같은 값만 받는다. 소수·int 범위 밖·공백·boolean 은
 *          잘라 받거나 기본값으로 넘기지 않고 사유를 돌려주며, 없는 인자(JSON null 포함)는 거절이 아니라 없음이다.
 */
class McpIntArgTest {

    private static IntArg read(Object value) {
        Map<String, Object> args = new HashMap<>();
        args.put("index", value);
        return McpToolSupport.intArg(args, "index");
    }

    @Test
    void integerValuesAreRead_fromNumbersAndNumericStrings() {
        assertThat(read(3).value()).isEqualTo(3);
        assertThat(read(3L).value()).isEqualTo(3);
        assertThat(read(2.0).value()).isEqualTo(2);
        assertThat(read(" 7 ").value()).isEqualTo(7);
        assertThat(read(-1).value()).isEqualTo(-1);
        assertThat(read(Integer.MAX_VALUE).value()).isEqualTo(Integer.MAX_VALUE);
    }

    @Test
    void aMissingOrNullArgumentIsAbsent_notRefused() {
        assertThat(McpToolSupport.intArg(Map.of(), "index").absent()).isTrue();
        assertThat(read(null).absent()).isTrue();
        assertThat(read(null).or(5)).isEqualTo(5);
    }

    @Test
    void aValueThatIsNotAnIntegerIsRefused() {
        for (Object value : new Object[] {"first", "", "  ", true, 1.9, "1.5", Double.NaN, Map.of()}) {
            IntArg arg = read(value);
            assertThat(arg.value()).as("%s", value).isNull();
            assertThat(arg.error()).as("%s", value).isEqualTo("'index' must be an integer");
        }
    }

    @Test
    void anIntegerOutsideTheIntRangeIsRefused_notTruncated() {
        for (Object value : new Object[] {4294967296L, 9999999999L, "9999999999", new BigInteger("1" + "0".repeat(30))}) {
            IntArg arg = read(value);
            assertThat(arg.value()).as("%s", value).isNull();
            assertThat(arg.error()).as("%s", value).startsWith("'index' must be an integer from ");
        }
    }
}
