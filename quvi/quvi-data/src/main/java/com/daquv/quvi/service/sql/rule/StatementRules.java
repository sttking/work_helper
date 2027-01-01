package com.daquv.quvi.service.sql.rule;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;

import lombok.extern.slf4j.Slf4j;

/**
 * 사람·에이전트가 쓴 문장을 DB Source 의 statement rule 로 판정하는 단 하나의 자리 — {@code SqlReadOnlyGuard} 옆에서 같은
 * 문장을 본다. 읽기 전용 판정과 달리 문구를 바꾸지 않고, 쓰기 승인과도 무관하다: 거절은 거절이다.
 */
@Slf4j
public final class StatementRules {

    private static final String SEPARATOR = ",";

    private StatementRules() {
    }

    /** 저장된 키 집합 — 모르는 키는 건너뛴다(집행할 규칙이 없다). 비었거나 null 이면 빈 집합. */
    public static Set<StatementRule> parse(String stored) {
        Set<StatementRule> rules = EnumSet.noneOf(StatementRule.class);
        if (stored == null || stored.isBlank()) {
            return rules;
        }
        for (String key : stored.split(SEPARATOR)) {
            String trimmed = key.strip();
            if (trimmed.isEmpty()) {
                continue;
            }
            StatementRule.ofKey(trimmed).ifPresentOrElse(rules::add,
                    () -> log.warn("[StatementRules] 모르는 규칙 키 — 건너뜀: {}", trimmed));
        }
        return rules;
    }

    /** 저장할 문자열 — 빈 집합은 null(Oracle 은 빈 문자열을 null 로 읽는다). 순서는 enum 선언 순서라 같은 집합은 같은 값이다. */
    public static String serialize(Set<StatementRule> rules) {
        if (rules == null || rules.isEmpty()) {
            return null;
        }
        return Arrays.stream(StatementRule.values()).filter(rules::contains).map(StatementRule::key)
                .collect(Collectors.joining(SEPARATOR));
    }

    /**
     * 이 DB Source 의 켜진 규칙으로 문장을 판정한다.
     *
     * <p>이름 해소 <b>이전</b>의 문장을 넘겨야 한다 — 펼쳐진 뒤에는 {@code *} 가 남지 않는다. 쓰기와 여러 문장도 문장마다 판정하고,
     * 읽지 못한 문장은 판정하지 않는다(읽기 전용 판정이 그 문장을 그대로 다룬다).
     *
     * @return 통과면 null, 거절이면 그대로 에이전트·사용자에게 나가는 안내
     */
    public static String check(DbSource source, String sql) {
        if (source == null || sql == null || sql.isBlank()) {
            return null;
        }
        Set<StatementRule> rules = parse(source.getStatementRules());
        if (rules.isEmpty()) {
            return null;
        }
        List<Expression> statements;
        try {
            // 쓰기의 Query Breakdown 과 같은 읽기 — parseOne 은 질의 하나만 받아, 쓰기 안의 SELECT 가 판정 없이 지나간다.
            statements = SqlAst.parseStatements(sql, Dialect.of(source.resolveDialect()));
        } catch (RuntimeException unreadable) {
            return null;
        }
        for (Expression statement : statements) {
            for (StatementRule rule : rules) {
                String reason = rule.violation(statement);
                if (reason != null) {
                    return reason;
                }
            }
        }
        return null;
    }
}
