package com.daquv.quvi.sqlast.dialect;

import com.daquv.quvi.sqlast.TokenizerConfig;
import com.daquv.quvi.sqlast.TokenizerConfig.QuotePair;

import java.util.List;
import java.util.Set;

/**
 * Databricks SQL (Spark 계열).
 *
 * <p>{@code DbType.DATABRICKS} 가 오랫동안 {@code postgres} 로 떨어져 있었다 — 근사가 조용히
 * 틀리는 자리였고, 그래서 이 방언이 여기 있다.
 */
public final class Databricks extends Dialect {

    private static final TokenizerConfig TOKENIZER = new TokenizerConfig(
            List.of(QuotePair.of('`')),
            true,
            Keywords.plus("ANTI", "CLUSTER", "DISTRIBUTE", "LATERAL", "PIVOT", "QUALIFY",
                    "SEMI", "SORT", "STRUCT", "TABLESAMPLE", "VIEW"),
            true, true);

    private static final Set<String> WORD_OPERATORS = Set.of("DIV", "RLIKE", "REGEXP");

    @Override
    public String token() {
        return "databricks";
    }

    @Override
    public TokenizerConfig tokenizerConfig() {
        return TOKENIZER;
    }

    @Override
    public boolean supportsLambda() {
        return true;
    }

    @Override
    public Set<String> wordOperators() {
        return WORD_OPERATORS;
    }

    /** 이 방언에 {@code TEXT} 는 없다. 문자열 타입의 이름은 {@code STRING} 이다. */
    @Override
    public String typeName(String canonical) {
        return "TEXT".equals(canonical) ? "STRING" : canonical;
    }

    @Override
    public Folding unquotedFolding() {
        return Folding.NONE;
    }

    /** BigQuery 와 같이 쉼표는 CROSS JOIN 이다. */
    @Override
    public String commaJoinKind() {
        return "CROSS";
    }

}
