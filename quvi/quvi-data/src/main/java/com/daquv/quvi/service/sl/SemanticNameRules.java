package com.daquv.quvi.service.sl;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.util.Utf8Text;

import java.util.Collection;
import java.util.Set;

/**
 * Expression·Join 이름의 모양. {@code [[이름]]} 인용으로 다른 곳에서 가리키므로 인용 문법과 부딪히는 글자는 못 쓴다.
 * 점은 {@code [[테이블.컬럼]]} 과 섞이고, 대괄호·줄바꿈은 인용을 끊는다.
 */
public final class SemanticNameRules {

    // name 컬럼은 VARCHAR(255) — Oracle 에서는 바이트라 문자 수로 재면 한글 이름이 저장 때 DB 오류로 떨어진다
    public static final int MAX_BYTES = 255;

    private SemanticNameRules() {
    }

    /** 바깥 공백을 다듬은 이름. 규칙을 어기면 {@link BusinessException}. */
    public static String validated(String name) {
        String trimmed = SemanticIdentityHelper.normalizeName(name);
        if (trimmed == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "이름은 필수입니다.");
        }
        if (Utf8Text.prefixEndWithinBytes(trimmed, MAX_BYTES) < trimmed.length()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이름이 너무 깁니다 — UTF-8 " + MAX_BYTES + "바이트 이하로 입력해주세요 (한글 약 "
                            + (MAX_BYTES / 3) + "자).");
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c == '.' || c == '[' || c == ']' || c == '\n' || c == '\r') {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "이름에는 점(.)·대괄호·줄바꿈을 쓸 수 없습니다 — [[테이블.컬럼]] 인용과 섞입니다: " + trimmed);
            }
        }
        return trimmed;
    }

    /**
     * Semantic Table 이름(논리 name·물리 tableName)이 이 version 의 Expression·Join·Semantic Context Skill 이름과 같으면
     * 거부한다 — 그대로 두면 {@code [[이름]]} 이 테이블 인용으로도 이름 인용으로도 읽힌다. 저장 쪽 검사와 같이 대소문자를
     * 접어 본다. null·빈 값은 건너뛴다.
     *
     * @param skillTitles 이 version 의 Semantic Context Skill 이름({@code SemanticContexts#citableTitles})
     */
    public static void rejectIfTableNameTaken(SemanticExpressionRepository expressions, SemanticJoinRepository joins,
                                              Collection<String> skillTitles, Long versionId, String... tableNames) {
        rejectIfTableNameTaken(expressions, joins, skillTitles, Set.of(), versionId, tableNames);
    }

    /**
     * @param joinsLeaving 같은 변경이 지울 Join 이름 — 겹침으로 세지 않는다
     */
    public static void rejectIfTableNameTaken(SemanticExpressionRepository expressions, SemanticJoinRepository joins,
                                              Collection<String> skillTitles, Collection<String> joinsLeaving,
                                              Long versionId, String... tableNames) {
        for (String raw : tableNames) {
            String name = SemanticIdentityHelper.normalizeName(raw);
            if (name == null) continue;
            if (expressions.existsByVersionIdAndNameIgnoreCase(versionId, name)) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "같은 이름의 Expression 이 있어 테이블 이름으로 쓸 수 없습니다 — [[" + name
                                + "]] 인용이 테이블과 섞입니다: " + name);
            }
            if (joinsLeaving.isEmpty()
                    ? joins.existsByVersionIdAndNameIgnoreCase(versionId, name)
                    : joins.findNamesByVersionId(versionId).stream()
                            .anyMatch(n -> n.equalsIgnoreCase(name) && !joinsLeaving.contains(n))) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "같은 이름의 Join 이 있어 테이블 이름으로 쓸 수 없습니다 — [[" + name
                                + "]] 인용이 테이블과 섞입니다: " + name);
            }
            if (skillTitles.stream().anyMatch(name::equalsIgnoreCase)) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "같은 이름의 Skill 이 있어 테이블 이름으로 쓸 수 없습니다 — [[" + name
                                + "]] 인용이 테이블과 섞입니다: " + name);
            }
        }
    }
}
