package com.daquv.quvi.sqlast.dialect;

import com.daquv.quvi.sqlast.TokenizerConfig;
import com.daquv.quvi.sqlast.TokenizerConfig.QuotePair;

import java.util.List;
import java.util.Set;

/**
 * MySQL. MariaDB 가 여기 붙는다.
 *
 * <p>기본 설정에서 {@code "…"} 는 <b>식별자가 아니라 문자열</b>이다({@code ANSI_QUOTES} 를 켜면
 * 반대). 배포마다 갈리는 값이라 여기서는 기본값을 따른다.
 */
public final class MySql extends Dialect {

    private static final TokenizerConfig TOKENIZER = new TokenizerConfig(
            List.of(QuotePair.of('`')),
            true,
            Keywords.plus("DIV", "FORCE", "IGNORE", "REGEXP", "RLIKE", "SEPARATOR",
                    "SQL_CALC_FOUND_ROWS", "STRAIGHT_JOIN", "USE", "XOR"),
            true, false, false, true, true, false, false);

    private static final Set<String> WORD_OPERATORS = Set.of("DIV", "MOD", "XOR");

    @Override
    public String token() {
        return "mysql";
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
    public Folding unquotedFolding() {
        return Folding.NONE;
    }

    /** {@code PIPES_AS_CONCAT} 를 켜지 않은 기본 설정에서 {@code ||} 는 논리합이다. */
    @Override
    public boolean pipesAsConcat() {
        return false;
    }

    @Override
    public boolean doubleAmpIsAnd() {
        return true;
    }

    @Override
    public Set<String> wordOperators() {
        return WORD_OPERATORS;
    }

}
