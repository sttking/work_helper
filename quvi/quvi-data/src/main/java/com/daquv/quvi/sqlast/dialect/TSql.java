package com.daquv.quvi.sqlast.dialect;

import com.daquv.quvi.sqlast.TokenizerConfig;
import com.daquv.quvi.sqlast.TokenizerConfig.QuotePair;

import java.util.List;
import java.util.Set;

/**
 * Microsoft SQL Server.
 *
 * <p>⚠️ <b>Sybase ASE 를 여기에 붙이지 않는다.</b> 공통 조상이 있어도 실측에서 3계층 실패가
 * 전부 나왔다 — 대괄호 식별자 부재 · {@code *=} 외부조인 · {@code AT ISOLATION} · {@code COMPUTE}.
 * 그쪽은 {@link Sybase} 다.
 */
public final class TSql extends Dialect {

    private static final TokenizerConfig TOKENIZER = new TokenizerConfig(
            List.of(QuotePair.of('"'), new QuotePair('[', ']')),
            false,
            Keywords.plus("APPLY", "OUTPUT", "PIVOT", "TOP", "UNPIVOT"),
            false, true);

    /** {@code INDEX} 는 없다 — 그 낱말만으로는 잠금이 아니고, 섞인 다른 힌트가 목록을 힌트로 만든다. */
    private static final Set<String> TABLE_HINTS = Set.of(
            "FASTFIRSTROW", "FORCESCAN", "FORCESEEK", "HOLDLOCK", "NOEXPAND", "NOLOCK", "NOWAIT", "PAGLOCK",
            "READCOMMITTED", "READCOMMITTEDLOCK", "READPAST", "READUNCOMMITTED", "REPEATABLEREAD", "ROWLOCK",
            "SERIALIZABLE", "SNAPSHOT", "SPATIAL_WINDOW_MAX_CELLS", "TABLOCK", "TABLOCKX", "UPDLOCK", "XLOCK");

    @Override
    public String token() {
        return "tsql";
    }

    @Override
    public TokenizerConfig tokenizerConfig() {
        return TOKENIZER;
    }

    @Override
    public Folding unquotedFolding() {
        return Folding.NONE;
    }

    @Override
    public Set<String> tableHintsWithoutWith() {
        return TABLE_HINTS;
    }

    @Override
    public boolean recursiveCteWithoutKeyword() {
        return true;
    }
}
