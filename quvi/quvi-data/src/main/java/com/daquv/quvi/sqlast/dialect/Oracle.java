package com.daquv.quvi.sqlast.dialect;

import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.Generator;
import com.daquv.quvi.sqlast.TokenizerConfig;
import com.daquv.quvi.sqlast.TokenizerConfig.QuotePair;
import com.daquv.quvi.sqlast.exp.DateStrToDate;
import com.daquv.quvi.sqlast.exp.Literal;

import java.util.List;
import java.util.Set;

/** Oracle. Tibero 가 여기 붙는다 — 문법 격차가 실측 6/6 으로 없었다. */
public final class Oracle extends Dialect {

    private static final TokenizerConfig TOKENIZER = new TokenizerConfig(
            List.of(QuotePair.of('"')),
            false,
            Keywords.plus("APPLY", "CONNECT", "CONNECT_BY_ROOT", "KEEP", "MINUS", "NOCYCLE", "PRIOR",
                    "SIBLINGS", "START"));

    private static final Set<String> PSEUDO_COLUMNS = Set.of(
            "ROWNUM", "ROWID", "LEVEL", "CONNECT_BY_ISLEAF", "CONNECT_BY_ISCYCLE", "ORA_ROWSCN");

    @Override
    public String token() {
        return "oracle";
    }

    @Override
    public TokenizerConfig tokenizerConfig() {
        return TOKENIZER;
    }

    /** 인용하지 않은 식별자를 대문자로 접는다 — postgres 와 반대다. */
    @Override
    public Folding unquotedFolding() {
        return Folding.UPPER;
    }

    /** {@code FROM t AS a} 는 Oracle 에서 문법 에러다. 컬럼 별칭의 AS 는 그대로 쓴다. */
    @Override
    public boolean supportsAsForTableAlias() {
        return false;
    }

    @Override
    public Generator generator() {
        return new OracleGenerator(this);
    }

    @Override
    protected Set<String> pseudoColumns() {
        return PSEUDO_COLUMNS;
    }

    @Override
    protected Set<String> pseudoTables() {
        return Set.of("DUAL");
    }

    /** {@code DATE '…'} 는 캐스트가 아니라 문자열→날짜 변환이다. TIMESTAMP 는 캐스트 그대로. */
    @Override
    public Expression typedLiteral(String type, Literal value) {
        if (!"DATE".equals(type)) {
            return super.typedLiteral(type, value);
        }
        DateStrToDate converted = new DateStrToDate();
        converted.set("this", value);
        return converted;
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
