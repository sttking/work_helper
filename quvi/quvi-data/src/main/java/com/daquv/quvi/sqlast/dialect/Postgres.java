package com.daquv.quvi.sqlast.dialect;

import com.daquv.quvi.sqlast.TokenizerConfig;
import com.daquv.quvi.sqlast.TokenizerConfig.QuotePair;

import java.util.List;

/** PostgreSQL. Redshift·Greenplum 계열이 여기 붙는다. */
public final class Postgres extends Dialect {

    private static final TokenizerConfig TOKENIZER = new TokenizerConfig(
            List.of(QuotePair.of('"')),
            false,
            Keywords.plus("ARRAY", "AT", "COLLATE", "ILIKE", "OVERLAPS", "RETURNING", "SIMILAR",
                    "TABLESAMPLE"),
            false, true, true, false, false, false, false, true);

    @Override
    public String token() {
        return "postgres";
    }

    @Override
    public TokenizerConfig tokenizerConfig() {
        return TOKENIZER;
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
    public boolean namesDifferByCase() {
        return true;
    }
}
