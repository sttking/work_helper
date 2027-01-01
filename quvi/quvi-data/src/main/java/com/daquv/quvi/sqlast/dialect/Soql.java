package com.daquv.quvi.sqlast.dialect;

import com.daquv.quvi.sqlast.TokenizerConfig;

import java.util.List;
import java.util.Set;

/**
 * Salesforce SOQL. 부모를 두지 않는다 — SQL 방언이 아니라 객체 질의어라 어느 SQL 에 붙여도 고유 문법이 조용히 다르게
 * 읽힌다: {@code 2024-01-15} 가 뺄셈으로, {@code TODAY} 가 컬럼으로, {@code Account.Name} 의 {@code Account} 가 테이블로.
 *
 * <p>FROM 은 객체 하나다. 부모 객체의 field 는 조인이 아니라 관계 경로({@code Account.Owner.Name})로 읽고, 식별자는
 * 인용할 수 없으며 대소문자를 가리지 않는다. 문자열 이스케이프는 역슬래시다 — 따옴표를 겹쳐 쓰는 것은 받지 않는다.
 */
public final class Soql extends Dialect {

    // CASE 는 SOQL 에 없는 식이고 Case 는 표준 객체 이름이다 — 예약하면 `FROM Case`·`Case.Subject` 가 CASE 식으로 읽힌다.
    private static final TokenizerConfig TOKENIZER = new TokenizerConfig(
            List.of(),
            false,
            Keywords.without(Keywords.COMMON, "CASE"),
            true, false, false, false, false, false, false, false, true);

    private static final Set<String> DATE_LITERALS = Set.of(
            "YESTERDAY", "TODAY", "TOMORROW",
            "LAST_WEEK", "THIS_WEEK", "NEXT_WEEK",
            "LAST_MONTH", "THIS_MONTH", "NEXT_MONTH",
            "LAST_90_DAYS", "NEXT_90_DAYS",
            "LAST_QUARTER", "THIS_QUARTER", "NEXT_QUARTER",
            "LAST_YEAR", "THIS_YEAR", "NEXT_YEAR",
            "LAST_FISCAL_QUARTER", "THIS_FISCAL_QUARTER", "NEXT_FISCAL_QUARTER",
            "LAST_FISCAL_YEAR", "THIS_FISCAL_YEAR", "NEXT_FISCAL_YEAR");

    private static final Set<String> PARAMETRIC_DATE_LITERALS = Set.of(
            "LAST_N_DAYS", "NEXT_N_DAYS", "N_DAYS_AGO",
            "LAST_N_WEEKS", "NEXT_N_WEEKS", "N_WEEKS_AGO",
            "LAST_N_MONTHS", "NEXT_N_MONTHS", "N_MONTHS_AGO",
            "LAST_N_QUARTERS", "NEXT_N_QUARTERS", "N_QUARTERS_AGO",
            "LAST_N_YEARS", "NEXT_N_YEARS", "N_YEARS_AGO",
            "LAST_N_FISCAL_QUARTERS", "NEXT_N_FISCAL_QUARTERS", "N_FISCAL_QUARTERS_AGO",
            "LAST_N_FISCAL_YEARS", "NEXT_N_FISCAL_YEARS", "N_FISCAL_YEARS_AGO");

    @Override
    public String token() {
        return "soql";
    }

    @Override
    public TokenizerConfig tokenizerConfig() {
        return TOKENIZER;
    }

    @Override
    public boolean supportsAsForTableAlias() {
        return false;
    }

    @Override
    public boolean supportsAsForColumnAlias() {
        return false;
    }

    @Override
    public boolean aliasesPlainColumns() {
        return false;
    }

    @Override
    public boolean relationshipPaths() {
        return true;
    }

    @Override
    public boolean derivedTables() {
        return false;
    }

    @Override
    public Set<String> dateLiterals() {
        return DATE_LITERALS;
    }

    @Override
    public Set<String> parametricDateLiterals() {
        return PARAMETRIC_DATE_LITERALS;
    }

    // SOQL 이 SELECT·WHERE·GROUP BY·ORDER BY 에서 받는 함수 전부 — 집계, 날짜, 값 표시, 위치.
    private static final Set<String> FUNCTIONS = Set.of(
            "COUNT", "COUNT_DISTINCT", "SUM", "AVG", "MIN", "MAX", "GROUPING",
            "CALENDAR_MONTH", "CALENDAR_QUARTER", "CALENDAR_YEAR", "DAY_IN_MONTH", "DAY_IN_WEEK", "DAY_IN_YEAR",
            "DAY_ONLY", "FISCAL_MONTH", "FISCAL_QUARTER", "FISCAL_YEAR", "HOUR_IN_DAY", "WEEK_IN_MONTH",
            "WEEK_IN_YEAR", "CONVERTTIMEZONE", "CONVERTCURRENCY", "TOLABEL", "FORMAT", "DISTANCE", "GEOLOCATION");

    @Override
    public boolean supportsJoins() {
        return false;
    }

    @Override
    public boolean arithmetic() {
        return false;
    }

    @Override
    public Set<String> knownFunctions() {
        return FUNCTIONS;
    }

    @Override
    public Set<String> wordArgumentFunctions() {
        return Set.of("FIELDS");
    }

    @Override
    public Set<String> selectWithFilters() {
        return Set.of("SECURITY_ENFORCED", "USER_MODE", "SYSTEM_MODE");
    }

    @Override
    public boolean picklistComparisons() {
        return true;
    }

    /**
     * 값의 모양은 파서와 짝이다 — 역슬래시 쌍을 그대로 둔 원문이라 쌍은 그대로 옮기고, 짝 없는 홑따옴표만 {@code \'} 로
     * 막는다. 겹친 {@code ''} 로 적으면 SOQL 은 거기서 문자열을 닫는다.
     */
    @Override
    public String stringLiteral(String prefix, String value) {
        StringBuilder out = new StringBuilder(value.length() + 2).append('\'');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\') {
                out.append(c).append(i + 1 < value.length() ? value.charAt(++i) : '\\');
            } else if (c == '\'') {
                out.append("\\'");
            } else {
                out.append(c);
            }
        }
        return out.append('\'').toString();
    }
}
