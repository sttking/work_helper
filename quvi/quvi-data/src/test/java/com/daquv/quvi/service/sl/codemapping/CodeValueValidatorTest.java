package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.dto.codemapping.CodeValueDto;
import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 수기 등록 code value 는 저장 <b>전에</b> 형태·규모·요청 내 중복을 판정하고,
 *          한 행이라도 걸리면 아무것도 저장하지 않는다.
 *
 *          <p>계약의 핵심은 *언제 저장을 막느냐* 가 아니라 <b>막는 시점</b> 이다: 저장은 성공하고
 *          조회만 0행이 되는 부류(zero-width·NBSP·선행/후행 공백)는 정규화로 교정하고, 조회 범위가
 *          조용히 넓어지는 부류(중복 코드명)는 입력 시점에 거부한다. 이 구분이 무너지면 사용자는
 *          원인을 알 수 없는 "등록은 됐는데 안 나옴" 을 만난다.
 *
 * Rule: CM-C9
 */
class CodeValueValidatorTest {

    private static final char ZERO_WIDTH_SPACE = 0x200B;
    private static final char ZERO_WIDTH_JOINER = 0x200D;
    private static final char BYTE_ORDER_MARK = 0xFEFF;
    private static final char NO_BREAK_SPACE = 0x00A0;

    private static CodeValueDto dto(String name, String codeValue) {
        return CodeValueDto.builder().name(name).codeValue(codeValue).build();
    }

    // ==================== 정규화 — 거부가 아니라 교정 ====================

    @Test
    @DisplayName("invariant — zero-width·NBSP·공백은 거부하지 않고 정규화한다")
    void normalizesInvisibleCharactersInsteadOfRejecting() {
        List<CodeValueDto> result = CodeValueValidator.validateAndNormalize(List.of(
                dto("  카카오뱅크  ", ZERO_WIDTH_SPACE + "004528"),
                dto("케이" + BYTE_ORDER_MARK + "뱅크", "0089" + ZERO_WIDTH_JOINER)), false);

        assertThat(result).extracting(CodeValueDto::getName)
                .containsExactly("카카오뱅크", "케이뱅크");
        assertThat(result).extracting(CodeValueDto::getCodeValue)
                .containsExactly("004528", "0089");
    }

    @Test
    @DisplayName("invariant — NBSP 는 일반 공백으로 바뀐다 (화면상 같은데 매칭이 깨지는 부류)")
    void convertsNbspToPlainSpace() {
        List<CodeValueDto> result = CodeValueValidator.validateAndNormalize(
                List.of(dto("카카오" + NO_BREAK_SPACE + "뱅크", "004528")), false);

        assertThat(result.get(0).getName()).isEqualTo("카카오 뱅크");
    }

    @Test
    @DisplayName("invariant — 선행 0은 보존된다 (은행·상품 코드의 흔한 모양)")
    void preservesLeadingZeros() {
        List<CodeValueDto> result = CodeValueValidator.validateAndNormalize(
                List.of(dto("카카오뱅크", "004528")), false);

        assertThat(result.get(0).getCodeValue()).isEqualTo("004528");
    }

    // ==================== 형태 ====================

    @Test
    @DisplayName("invariant — 코드명/코드값 누락은 거부")
    void rejectsMissingFields() {
        assertThatThrownBy(() -> CodeValueValidator.validateAndNormalize(
                List.of(dto("카카오뱅크", "  ")), false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("모두 필수");
    }

    @Test
    @DisplayName("invariant — 컬럼 폭 초과는 절삭이 아니라 거부")
    void rejectsOverlongValue() {
        String tooLong = "a".repeat(CodeValueValidator.MAX_BYTES + 1);

        assertThatThrownBy(() -> CodeValueValidator.validateAndNormalize(
                List.of(dto("이름", tooLong)), false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("1행: 코드값이 UTF-8 500바이트");
    }

    // Oracle VARCHAR2(500) 은 바이트 폭이라, 문자 수로 재면 한글 167~500자가 검증을 지나 DB 에서 행 번호 없이 거절된다.
    @Test
    @DisplayName("invariant — 폭은 UTF-8 바이트로 잰다: 한글 167자(501바이트)는 거부, 166자(498바이트)는 통과")
    void measuresWidthInUtf8Bytes() {
        assertThatThrownBy(() -> CodeValueValidator.validateAndNormalize(
                List.of(dto("가".repeat(167), "001")), false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("1행: 코드명이 UTF-8 500바이트")
                .hasMessageContaining("(501바이트)");

        assertThatCode(() -> CodeValueValidator.validateAndNormalize(
                List.of(dto("가".repeat(166), "001")), false))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("invariant — 탭·줄바꿈 같은 제어문자는 거부 (SQL 리터럴에 박히면 매칭이 깨진다)")
    void rejectsControlCharacters() {
        assertThatThrownBy(() -> CodeValueValidator.validateAndNormalize(
                List.of(dto("카카오\t뱅크", "004528")), false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("제어문자");
    }

    // ==================== 규모 ====================

    @Test
    @DisplayName("property — 한 요청 2000행 상한")
    void rejectsOversizedRequest() {
        List<CodeValueDto> tooMany = new ArrayList<>();
        for (int i = 0; i <= CodeValueValidator.MAX_ROWS_PER_REQUEST; i++) {
            tooMany.add(dto("name" + i, "code" + i));
        }

        assertThatThrownBy(() -> CodeValueValidator.validateAndNormalize(tooMany, false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("2000건");
    }

    @Test
    @DisplayName("property — 상한 그대로(2000행)는 통과")
    void acceptsExactlyMaxRows() {
        List<CodeValueDto> exact = new ArrayList<>();
        for (int i = 0; i < CodeValueValidator.MAX_ROWS_PER_REQUEST; i++) {
            exact.add(dto("name" + i, "code" + i));
        }

        assertThatCode(() -> CodeValueValidator.validateAndNormalize(exact, false))
                .doesNotThrowAnyException();
    }

    // ==================== 요청 내 중복 ====================

    @Test
    @DisplayName("invariant — 완전 동일 행 중복은 allowDuplicateName 과 무관하게 거부")
    void rejectsExactDuplicateRowsEvenWhenDuplicateNamesAllowed() {
        List<CodeValueDto> dup = List.of(dto("카카오뱅크", "004528"), dto("카카오뱅크", "004528"));

        assertThatThrownBy(() -> CodeValueValidator.validateAndNormalize(dup, true))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("완전히 동일한 행");
    }

    @Test
    @DisplayName("invariant — 같은 코드명 + 다른 코드값은 기본 거부 (WHERE 가 IN 으로 벌어지는 부류)")
    void rejectsDuplicateNameByDefault() {
        List<CodeValueDto> dup = List.of(dto("카카오뱅크", "090"), dto("카카오뱅크", "004528"));

        assertThatThrownBy(() -> CodeValueValidator.validateAndNormalize(dup, false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("다중 코드값 허용");
    }

    @Test
    @DisplayName("invariant — allowDuplicateName 을 명시하면 같은 코드명의 다중 코드값 허용")
    void allowsDuplicateNameWhenExplicitlyOptedIn() {
        List<CodeValueDto> dup = List.of(dto("카카오뱅크", "090"), dto("카카오뱅크", "004528"));

        List<CodeValueDto> result = CodeValueValidator.validateAndNormalize(dup, true);

        assertThat(result).hasSize(2);
    }

    @Test
    @DisplayName("invariant — 정규화 후에 중복이 되는 행도 잡는다 (공백만 다른 재입력)")
    void detectsDuplicatesAfterNormalization() {
        List<CodeValueDto> dup = List.of(dto("카카오뱅크", "004528"), dto(" 카카오뱅크 ", "004528 "));

        assertThatThrownBy(() -> CodeValueValidator.validateAndNormalize(dup, true))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("완전히 동일한 행");
    }

    @Test
    @DisplayName("invariant — 쌍 키가 접히지 않는다 (\"a b\",\"c\" 와 \"a\",\"b c\" 는 다른 행)")
    void doesNotConflateRowsThatShareAConcatenation() {
        List<CodeValueDto> rows = List.of(dto("가 나", "다"), dto("가", "나 다"));

        assertThatCode(() -> CodeValueValidator.validateAndNormalize(rows, true))
                .doesNotThrowAnyException();
    }

    // ==================== 전량 거부 ====================

    @Test
    @DisplayName("invariant — 한 행이라도 걸리면 전량 거부 (부분 성공 금지)")
    void rejectsWholeRequestWhenAnyRowIsInvalid() {
        List<CodeValueDto> mixed = List.of(
                dto("카카오뱅크", "004528"),
                dto("", "0089"),
                dto("토스뱅크", "0092"));

        assertThatThrownBy(() -> CodeValueValidator.validateAndNormalize(mixed, false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("아무것도 저장되지 않았습니다");
    }

    @Test
    @DisplayName("invariant — 입력 DTO 를 변형하지 않는다 (거부 시 호출자 상태 보존)")
    void doesNotMutateInputDtos() {
        CodeValueDto input = dto("  카카오뱅크  ", "004528");

        CodeValueValidator.validateAndNormalize(List.of(input), false);

        assertThat(input.getName()).isEqualTo("  카카오뱅크  ");
    }
}
