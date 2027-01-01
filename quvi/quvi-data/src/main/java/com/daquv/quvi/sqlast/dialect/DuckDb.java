package com.daquv.quvi.sqlast.dialect;

import com.daquv.quvi.sqlast.TokenizerConfig;
import com.daquv.quvi.sqlast.TokenizerConfig.QuotePair;

import java.util.List;

/** DuckDB. federation 조립이 이 방언으로 돈다. */
public final class DuckDb extends Dialect {

    private static final TokenizerConfig TOKENIZER = new TokenizerConfig(
            List.of(QuotePair.of('"')),
            false,
            Keywords.plus("ASOF", "EXCLUDE", "POSITIONAL", "QUALIFY", "SAMPLE", "SIMILAR",
                    "STRUCT", "TABLESAMPLE"),
            false, true, false, false, false, false, false, true);

    @Override
    public String token() {
        return "duckdb";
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
    public boolean arrowIsJsonExtract() {
        return true;
    }

    @Override
    public boolean tildeIsRegexpMatch() {
        return true;
    }

    @Override
    public Folding unquotedFolding() {
        return Folding.NONE;
    }
}
