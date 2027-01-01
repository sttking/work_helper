package com.daquv.quvi.sqlast.dialect;

import com.daquv.quvi.sqlast.TokenizerConfig;
import com.daquv.quvi.sqlast.TokenizerConfig.QuotePair;

import java.util.List;

/**
 * IBM Db2 (LUW 기준). {@code postgres} 근사를 대체한다 — 근사는 파싱 실패보다 <b>조용한 오파싱</b>이
 * 문제였다: {@code SELECT CURRENT DATE FROM SYSIBM.SYSDUMMY1} 이 에러 없이 "컬럼 CURRENT + 별칭 DATE"
 * 로 읽혔고, {@code CURRENT DATE - 1 DAY} 의 {@code DAY} 도 별칭이 됐다.
 *
 * <p>z/OS·IBM i 는 같은 토큰으로 붙되 검증된 적이 없다 — LUW 컨테이너의 초록이 그쪽의 초록을
 * 보장하지 않는다.
 */
public final class Db2 extends Dialect {

    // READ 는 `FOR READ ONLY` 를 별칭에서 떼어 내려고, OPTIMIZE 는 `OPTIMIZE FOR n ROWS` 때문에 예약한다.
    private static final TokenizerConfig TOKENIZER = new TokenizerConfig(
            List.of(QuotePair.of('"')),
            false,
            Keywords.plus("OPTIMIZE", "READ"));

    @Override
    public String token() {
        return "db2";
    }

    @Override
    public TokenizerConfig tokenizerConfig() {
        return TOKENIZER;
    }

    /** 인용하지 않은 식별자를 대문자로 접는다 — Oracle 과 같고 postgres 와 반대다. */
    @Override
    public Folding unquotedFolding() {
        return Folding.UPPER;
    }

    @Override
    public boolean spacedSpecialRegisters() {
        return true;
    }

    @Override
    public boolean labeledDurations() {
        return true;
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
