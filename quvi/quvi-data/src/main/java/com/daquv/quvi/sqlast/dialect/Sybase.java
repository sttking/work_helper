package com.daquv.quvi.sqlast.dialect;

import com.daquv.quvi.sqlast.TokenizerConfig;
import com.daquv.quvi.sqlast.TokenizerConfig.QuotePair;

import java.util.List;

/**
 * Sybase ASE (SAP Adaptive Server Enterprise). {@code tsql} 과 조상이 같지만 붙이지 않는다 —
 * 대괄호 식별자가 없고, {@code *=}/{@code =*} 외부조인·{@code AT ISOLATION}·{@code COMPUTE}·
 * {@code PLAN}·괄호 없는 테이블 힌트가 따로 있다.
 *
 * <p>⚠️ <b>{@code quoted_identifier} 는 서버 기본값(off)을 가정한다</b> — {@code "…"} 는 식별자가
 * 아니라 <b>문자열</b>이다. 켜 둔 배포가 오면 {@code doubleQuotedString} 하나를 뒤집는 것이 아니라
 * 그 배포의 토큰 하나를 따로 세워야 한다(같은 글자를 두 뜻으로 읽는 방언 하나는 성립하지 않는다).
 * 인용 쌍에 {@code "} 를 남겨 두는 이유는 <b>쓰기</b> 때문이다: 별칭 자리의 {@code AS "col"} 은
 * 인용 식별자로 읽히고, 되돌릴 때 같은 글자로 나가야 다시 같은 자리에서 같은 뜻이 된다.
 */
public final class Sybase extends Dialect {

    // TOP 은 12.5.3 부터. LIMIT/OFFSET/FETCH 는 공통 예약어라 읽히지만 ASE 에는 없다 — 원문에
    // 있던 것을 그대로 되돌릴 뿐, 이 방언이 그 절을 만들어 내지는 않는다.
    private static final TokenizerConfig TOKENIZER = new TokenizerConfig(
            List.of(QuotePair.of('"')),
            true,
            Keywords.plus("AT", "BROWSE", "COMPUTE", "HOLDLOCK", "ISOLATION", "NOHOLDLOCK", "PARALLEL",
                    "PLAN", "READ", "READPAST", "SHARED", "TOP"));

    @Override
    public String token() {
        return "sybase";
    }

    @Override
    public TokenizerConfig tokenizerConfig() {
        return TOKENIZER;
    }

    /** 기본 정렬 순서가 binary 라 인용하지 않은 식별자도 대소문자를 접지 않는다. */
    @Override
    public Folding unquotedFolding() {
        return Folding.NONE;
    }

    @Override
    public boolean legacyOuterJoinOperators() {
        return true;
    }

    @Override
    public boolean parenAfterTableIsIndexHint() {
        return true;
    }

    @Override
    public boolean assignmentAliasInProjection() {
        return true;
    }
}
