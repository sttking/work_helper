package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.dto.codemapping.CodeValueDto;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.util.Utf8Text;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 수기 등록 code value 의 형태·규모·요청 내 중복 검증.
 *
 * <p>한 행이라도 걸리면 전량 거부한다 — 유효 행만 넣고 나머지를 리포트하면, 사용자가 입력을 고쳐
 * 다시 올릴 때 앞서 들어간 행이 중복으로 쌓인다.
 *
 * <p>정규화(zero-width 제거·NBSP→공백·trim)는 거부가 아니라 <b>교정</b>이다: 화면상 구분되지 않는
 * 문자가 코드값 완전일치를 깨면 저장은 성공하고 조회만 0행이 되어 원인이 드러나지 않는다.
 */
public final class CodeValueValidator {

    /**
     * {@code quvi_code_value.name} / {@code code_value} 컬럼 폭 — 문자가 아니라 UTF-8 바이트. 문자로 재면 Oracle
     * 에서만 한글 167자 이상이 검증을 지나 DB 에서 행 번호 없이 거절된다 ({@link Utf8Text}).
     */
    public static final int MAX_BYTES = 500;

    /** 한 요청의 행 수 상한 — 단일 트랜잭션 saveAll 의 메모리·타임아웃 방어. */
    public static final int MAX_ROWS_PER_REQUEST = 2000;

    /** 거부 메시지에 나열할 행의 최대 개수 (전체 개수는 별도 표기). */
    private static final int MAX_REPORTED_ERRORS = 20;

    /** 제어문자라 입력에 등장할 수 없다 — (name, codeValue) 쌍 키의 구분자. */
    private static final char PAIR_KEY_SEPARATOR = 0;

    private static final char ZERO_WIDTH_SPACE = 0x200B;
    private static final char ZERO_WIDTH_NON_JOINER = 0x200C;
    private static final char ZERO_WIDTH_JOINER = 0x200D;
    private static final char BYTE_ORDER_MARK = 0xFEFF;
    private static final char NO_BREAK_SPACE = 0x00A0;

    private CodeValueValidator() {}

    /**
     * @param allowDuplicateName true 면 한 요청 안에서 같은 코드명이 여러 코드값을 갖는 것을 허용
     *                           (완전 동일 행 중복은 이 값과 무관하게 거부).
     * @return 정규화된 새 DTO 리스트 (입력 리스트·원소는 변경하지 않는다). 순서 보존.
     * @throws BusinessException 한 행이라도 규칙 위반 시 — 아무것도 저장되지 않는다.
     */
    public static List<CodeValueDto> validateAndNormalize(List<CodeValueDto> dtos, boolean allowDuplicateName) {
        if (dtos == null || dtos.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "등록할 Code Value가 없습니다.");
        }
        if (dtos.size() > MAX_ROWS_PER_REQUEST) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "한 번에 등록할 수 있는 Code Value는 " + MAX_ROWS_PER_REQUEST + "건입니다. "
                            + "요청 " + dtos.size() + "건 — 나눠서 등록해주세요.");
        }

        List<String> errors = new ArrayList<>();
        List<CodeValueDto> normalized = new ArrayList<>(dtos.size());
        Set<String> seenPairs = new HashSet<>();
        Map<String, String> firstCodeValueByName = new HashMap<>();

        for (int i = 0; i < dtos.size(); i++) {
            int rowNo = i + 1;
            CodeValueDto dto = dtos.get(i);
            String name = normalize(dto == null ? null : dto.getName());
            String codeValue = normalize(dto == null ? null : dto.getCodeValue());

            if (name.isEmpty() || codeValue.isEmpty()) {
                errors.add(rowNo + "행: 코드명과 코드값은 모두 필수입니다.");
                continue;
            }
            if (exceedsColumnWidth(name)) {
                errors.add(rowNo + "행: 코드명이 " + widthLabel() + "를 넘습니다 (" + utf8Bytes(name) + "바이트).");
                continue;
            }
            if (exceedsColumnWidth(codeValue)) {
                errors.add(rowNo + "행: 코드값이 " + widthLabel() + "를 넘습니다 (" + utf8Bytes(codeValue) + "바이트).");
                continue;
            }
            if (hasControlChar(name) || hasControlChar(codeValue)) {
                errors.add(rowNo + "행: 탭·줄바꿈 같은 제어문자는 코드명/코드값에 쓸 수 없습니다.");
                continue;
            }

            String pairKey = name + PAIR_KEY_SEPARATOR + codeValue;
            if (!seenPairs.add(pairKey)) {
                errors.add(rowNo + "행: 같은 입력 안에 완전히 동일한 행이 중복됩니다 — \"" + name + "," + codeValue + "\".");
                continue;
            }
            String firstCodeValue = firstCodeValueByName.putIfAbsent(name, codeValue);
            if (firstCodeValue != null && !allowDuplicateName) {
                errors.add(rowNo + "행: 코드명 \"" + name + "\"이 같은 입력 안에서 서로 다른 코드값("
                        + firstCodeValue + ", " + codeValue + ")을 갖습니다. "
                        + "값을 바꾸려면 한 줄만 남기고, 두 코드값을 함께 쓰려면 \"다중 코드값 허용\"을 켜주세요.");
                continue;
            }

            normalized.add(CodeValueDto.builder()
                    .name(name)
                    .codeValue(codeValue)
                    .source(dto.getSource())
                    .build());
        }

        if (!errors.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, buildMessage(errors));
        }
        return normalized;
    }

    /**
     * zero-width 문자 제거 · NBSP → 일반 공백 · 앞뒤 trim. null 이면 빈 문자열.
     *
     * <p>웹/Excel 복붙으로 딸려오는 zero-width·BOM 은 화면에 보이지 않아, 남겨두면 코드값
     * 완전일치가 조용히 깨진다. 저장 쪽만 공백이 남아도 reverse 는 trim 후 조회하므로 영구
     * 미스매치가 된다.
     */
    public static String normalize(String raw) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == ZERO_WIDTH_SPACE || c == ZERO_WIDTH_NON_JOINER
                    || c == ZERO_WIDTH_JOINER || c == BYTE_ORDER_MARK) {
                continue;
            }
            sb.append(c == NO_BREAK_SPACE ? ' ' : c);
        }
        return sb.toString().trim();
    }

    public static boolean exceedsColumnWidth(String value) {
        return utf8Bytes(value) > MAX_BYTES;
    }

    /** 거부·경고 문구에 쓰는 컬럼 폭 표기 — 조사는 '를'. */
    public static String widthLabel() {
        return "UTF-8 " + MAX_BYTES + "바이트(한글 약 " + (MAX_BYTES / 3) + "자)";
    }

    private static int utf8Bytes(String s) {
        return s.codePoints().map(Utf8Text::charUtf8Bytes).sum();
    }

    private static boolean hasControlChar(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c == 0x7F) return true;
        }
        return false;
    }

    private static String buildMessage(List<String> errors) {
        StringBuilder sb = new StringBuilder("Code Value 등록이 거부되었습니다 (")
                .append(errors.size()).append("건 오류 — 아무것도 저장되지 않았습니다).\n");
        int shown = Math.min(errors.size(), MAX_REPORTED_ERRORS);
        for (int i = 0; i < shown; i++) {
            sb.append(errors.get(i)).append('\n');
        }
        if (errors.size() > shown) {
            sb.append("... 외 ").append(errors.size() - shown).append("건");
        }
        return sb.toString().trim();
    }
}
