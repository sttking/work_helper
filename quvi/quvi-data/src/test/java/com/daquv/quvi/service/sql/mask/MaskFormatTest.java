package com.daquv.quvi.service.sql.mask;

import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.entity.MaskFormat.Separators;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 규칙이 값에 맞지 않아 한 글자도 가리지 못하면 원본 대신 전부 가린다. 목록의 방식(NAME·ACNO·
 * CARD·PHONE)은 고객이 넘긴 마스킹 함수가 정의하는 값에서 그 함수와 같은 결과를 내고, 그 함수가 그대로 두거나
 * 예외로 멈추는 값은 가린다. 저장된 형태는 다시 읽어도 같은 규칙이고, 읽지 못하는 저장값은 전부 가림이다.
 */
class MaskFormatTest {

    // ===== 고객사가 넘긴 함수 — 비교 기준이라 받은 그대로 옮겼다 =====

    private static String secMaskNumber(String srcStr) {
        srcStr = srcStr.trim();
        if (srcStr.length() == 0) return "";
        char[] a = srcStr.toCharArray();
        if (a.length > 10) {
            a[5] = '*'; a[6] = '*'; a[9] = '*'; a[10] = '*';
        } else {
            a[4] = '*'; a[5] = '*'; a[8] = '*'; a[9] = '*';
        }
        return String.copyValueOf(a);
    }

    private static String secMaskName(String srcStr) {
        String s = srcStr.replaceAll("\\p{Space}", "").trim();
        if (s.length() == 0) return "";
        char[] a = s.toCharArray();
        if (s.length() > 2) {
            for (int i = 1; i < a.length - 1; i++) a[i] = '*';
        } else if (s.length() == 2) {
            a[1] = '*';
        }
        return String.copyValueOf(a);
    }

    private static String secMaskByLen(String srcStr) {
        String s = srcStr.replaceAll("[^0-9]", "");
        if (s.length() == 0) return "";
        char[] a = s.toCharArray();
        if (s.length() > 9) {
            for (int i = s.length() - 5; i < s.length(); i++) a[i] = '*';
        }
        return String.copyValueOf(a);
    }

    private static String secMaskCdNo(String srcStr) {
        if (srcStr == null || "".equals(srcStr)) return "";
        char[] a = srcStr.toCharArray();
        for (int i = 6; i < 12; i++) a[i] = '*';
        return String.copyValueOf(a);
    }

    private static void sameAsCustomerFunction(MaskFormat format, UnaryOperator<String> customer, List<String> values) {
        for (String v : values) {
            assertThat(format.apply(v)).as(format + " on " + v).isEqualTo(customer.apply(v));
        }
    }

    @Test
    void presetsMatchTheCustomerFunctionsWhereThoseFunctionsMaskSomething() {
        sameAsCustomerFunction(MaskFormat.NAME, MaskFormatTest::secMaskName,
                List.of("홍길동", "남궁민수", "김구", "홍 길동", "Hong Gildong"));
        sameAsCustomerFunction(MaskFormat.ACNO, MaskFormatTest::secMaskByLen,
                List.of("123-456-789012", "1234-56-7890123", "1234567890", "110123456789"));
        sameAsCustomerFunction(MaskFormat.CARD, MaskFormatTest::secMaskCdNo,
                List.of("1234567812345678", "9410123412341234"));
        sameAsCustomerFunction(MaskFormat.PHONE, MaskFormatTest::secMaskNumber,
                List.of("010-1234-5678", "01012345678", "0212345678", "02-123-4567"));
    }

    @Test
    void valuesTheCustomerFunctionsLeaveOrCrashOnAreMaskedInstead() {
        // 원래 함수: 1글자 이름은 그대로, 9자리 이하 계좌는 그대로, 12자 미만 카드·10자 미만 전화는 예외.
        assertThat(MaskFormat.NAME.apply("이")).isEqualTo("*");
        assertThat(MaskFormat.ACNO.apply("123456789")).isEqualTo("***");
        assertThat(MaskFormat.CARD.apply("12345")).isEqualTo("***");
        assertThat(MaskFormat.PHONE.apply("1234")).isEqualTo("***");
    }

    @Test
    void aRuleThatMasksNothingFallsBackToFullMask() {
        MaskFormat neverMatches = MaskFormat.parse(
                "{\"type\":\"REGEX\",\"steps\":[{\"find\":\"^zzz$\",\"replace\":\"***\"}]}");
        MaskFormat.Applied applied = neverMatches.applyDetailed("010-1234-5678");
        assertThat(applied.text()).isEqualTo("***");
        assertThat(applied.fellBack()).isTrue();

        // 서식 문자뿐인 값 — 셀 글자가 하나도 없다.
        assertThat(MaskFormat.CARD.applyDetailed("----").fellBack()).isTrue();
    }

    @Test
    void separatorsAreKeptInPlaceAndNotCounted() {
        assertThat(MaskFormat.CARD.apply("1234-5678-1234-5678")).isEqualTo("1234-56**-****-5678");
        assertThat(MaskFormat.CARD.apply("371234567890123")).isEqualTo("371234*****0123");
        assertThat(MaskFormat.PHONE.withSeparators(Separators.KEEP).apply("010-1234-5678"))
                .isEqualTo("010-12**-56**");
        assertThat(MaskFormat.LAST4.withSeparators(Separators.KEEP).apply("010-1234-5678"))
                .isEqualTo("***-****-5678");
    }

    @Test
    void aDeeplyRecursingRegexMasksThatCellInsteadOfFailingTheResult() {
        // 긴 text 칸에서 교대 반복이 깊게 재귀하면 StackOverflowError(Error)가 난다 — 새면 결과 page·내려받기 전체가 실패한다.
        MaskFormat deep = MaskFormat.parse(
                "{\"type\":\"REGEX\",\"steps\":[{\"find\":\"^(.|\\\\s)*$\",\"replace\":\"*\"}],\"separators\":\"COUNT\"}");

        assertThat(deep.apply("가".repeat(50_000))).isEqualTo("***");
    }

    @Test
    void anAsteriskAlreadyInTheValueIsNotCountedAsMasked() {
        // PHONE 이 하나도 맞지 않은 값 — 앞의 '*' 를 가린 글자로 세면 "전부 가림" 을 건너뛰고 원본이 나간다.
        MaskFormat.Applied applied = MaskFormat.PHONE.applyDetailed("*0101234");

        assertThat(applied.text()).isEqualTo("***");
        assertThat(applied.fellBack()).isTrue();
        assertThat(MaskFormat.PHONE.apply("*0101234")).isEqualTo("***");
    }

    @Test
    void theTwoFormatsStoredBeforeRulesKeepTheirOldOutput() {
        // 업그레이드만으로 이미 저장된 HEAD_TAIL·LAST4 의 결과가 바뀌면 이메일의 '@'·'.' 자리와 도메인 길이가 드러난다.
        assertThat(MaskFormat.HEAD_TAIL.apply("ab@x.com")).isEqualTo("a******m");
        assertThat(MaskFormat.HEAD_TAIL.apply("홍길동")).isEqualTo("홍*동");
        assertThat(MaskFormat.HEAD_TAIL.apply("ab")).isEqualTo("***");
        assertThat(MaskFormat.LAST4.apply("010-1234-5678")).isEqualTo("*********5678");
        assertThat(MaskFormat.LAST4.apply("1234")).isEqualTo("***");
    }

    @Test
    void storedFormReadsBackAsTheSameRule() {
        for (MaskFormat preset : MaskFormat.PRESETS) {
            assertThat(MaskFormat.of(preset.token())).isEqualTo(preset);
        }
        MaskFormat override = MaskFormat.CARD.withSeparators(Separators.STRIP);
        assertThat(override.presetId()).isEqualTo("CARD");
        assertThat(MaskFormat.of(override.token()).apply("1234-5678-1234-5678")).isEqualTo("123456******5678");

        MaskFormat custom = MaskFormat.fromSpec(Map.of("type", "POSITION", "mode", "END", "count", 3));
        assertThat(custom.presetId()).isNull();
        assertThat(MaskFormat.of(custom.token())).isEqualTo(custom);
        assertThat(custom.apply("abcdef")).isEqualTo("abc***");

        // 목록의 방식에 그 방식의 기본값을 주면 이름 하나로 남는다.
        assertThat(MaskFormat.PHONE.withSeparators(Separators.COUNT).token()).isEqualTo("PHONE");
    }

    @Test
    void unreadableStoredValueIsFullMask_butSavingItIsRejectedWithAReason() {
        assertThat(MaskFormat.of("NOT_A_FORMAT")).isEqualTo(MaskFormat.FULL);
        assertThat(MaskFormat.of("{broken")).isEqualTo(MaskFormat.FULL);

        assertThatThrownBy(() -> MaskFormat.parse("NOT_A_FORMAT"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Unknown");
        assertThatThrownBy(() -> MaskFormat.parse(
                "{\"type\":\"REGEX\",\"steps\":[{\"find\":\"(\",\"replace\":\"*\"}]}"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Step 1");
        // 그룹 참조는 치환할 때 틀린다 — 저장 전에 잡혀야 한다.
        assertThatThrownBy(() -> MaskFormat.parse(
                "{\"type\":\"REGEX\",\"steps\":[{\"find\":\"(a)\",\"replace\":\"$2\"}]}"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Step 1");
    }
}
