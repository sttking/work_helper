package com.daquv.quvi.sqlast.dialect;

import com.daquv.quvi.sqlast.TokenizerConfig;
import com.daquv.quvi.sqlast.TokenizerConfig.QuotePair;

import java.util.List;

/** Snowflake. */
public final class Snowflake extends Dialect {

    private static final TokenizerConfig TOKENIZER = new TokenizerConfig(
            List.of(QuotePair.of('"')),
            false,
            Keywords.plus("CONNECT", "EXCLUDE", "ILIKE", "LATERAL", "MATCH_RECOGNIZE", "MINUS",
                    "NOCYCLE", "PIVOT", "PRIOR", "QUALIFY", "SAMPLE", "SIBLINGS", "START", "UNPIVOT"),
            true, false);

    @Override
    public String token() {
        return "snowflake";
    }

    @Override
    public TokenizerConfig tokenizerConfig() {
        return TOKENIZER;
    }

    /** {@code v:field} — 다른 방언에서 {@code :name} 은 바인드 자리지만 여기서는 반쯤 구조화된 값의 필드다. */
    @Override
    public boolean colonIsFieldAccess() {
        return true;
    }

    /** 이 방언에 {@code TEXT} 는 없다. 문자열 타입의 이름은 {@code STRING} 이다. */
    @Override
    public String typeName(String canonical) {
        return "TEXT".equals(canonical) ? "STRING" : canonical;
    }

    /** Oracle 과 같이 대문자로 접는다. */
    @Override
    public Folding unquotedFolding() {
        return Folding.UPPER;
    }

    @Override
    public boolean recursiveCteWithoutKeyword() {
        return true;
    }

    @Override
    public boolean namesDifferByCase() {
        return true;
    }
}
