package com.daquv.quvi.sqlast.dialect;

import com.daquv.quvi.sqlast.TokenizerConfig;
import com.daquv.quvi.sqlast.TokenizerConfig.QuotePair;

import java.util.List;

/**
 * SQLite. 식별자 인용이 <b>셋 다</b> 열려 있다({@code "…"} · {@code `…`} · {@code [ … ]}).
 *
 * <p>⚠️ {@code "…"} 는 식별자지만, 그 이름의 컬럼이 없으면 SQLite 가 <b>문자열 리터럴로 되읽는다</b>
 * (호환용 동작). 파서는 식별자로 읽으므로 여기서는 갈리지 않고, 실행 결과만 에러 없이 달라진다 —
 * SQL 을 조립하는 쪽이 백틱을 쓰는 이유다({@code DialectSyntax.quoteIdentifier}).
 *
 * <p>함정: 인용 쌍의 <b>첫 번째</b>가 재작성이 내는 부호다({@code Generator}). 백틱을 맨 앞에서 옮기면
 * 다시 쓴 질의의 없는 컬럼이 오류 대신 문자열이 된다.
 */
public final class Sqlite extends Dialect {

    // PERCENT 는 SQLite 예약어가 아니고 별칭으로 실제로 쓰인다({@code … * 100 / COUNT(id) percent}) —
    // 예약해 두면 그 질의가 이 방언에서만 못 읽힌다. 쓰는 문법(TOP n PERCENT 등)도 SQLite 에 없다.
    private static final TokenizerConfig TOKENIZER = new TokenizerConfig(
            List.of(QuotePair.of('`'), QuotePair.of('"'), new QuotePair('[', ']')),
            false,
            Keywords.without(Keywords.plus("GLOB", "REGEXP"), "PERCENT"));

    @Override
    public String token() {
        return "sqlite";
    }

    @Override
    public TokenizerConfig tokenizerConfig() {
        return TOKENIZER;
    }

    /** 대소문자를 가리지 않되 적은 대로 둔다 — 카탈로그({@code sqlite_master})에도 선언한 철자 그대로 든다. */
    @Override
    public Folding unquotedFolding() {
        return Folding.NONE;
    }

    @Override
    public boolean recursiveCteWithoutKeyword() {
        return true;
    }
}
