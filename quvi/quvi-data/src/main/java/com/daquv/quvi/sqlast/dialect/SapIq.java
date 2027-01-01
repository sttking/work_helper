package com.daquv.quvi.sqlast.dialect;

import com.daquv.quvi.sqlast.TokenizerConfig;
import com.daquv.quvi.sqlast.TokenizerConfig.QuotePair;

import java.util.List;
import java.util.Set;

/**
 * SAP IQ. 같은 jConnect 로 붙고 이름에 Sybase 가 남아 있지만 {@link Sybase}(ASE)에 붙이지 않는다 —
 * IQ 는 SQL Anywhere 계열이라 같은 글자를 ASE 와 <b>반대로</b> 읽는 자리가 있다.
 *
 * <p>⚠️ <b>{@code "…"} 는 식별자다</b>({@code quoted_identifier} 기본 on). ASE 방언으로 읽으면
 * {@code WHERE "col" = 'x'} 가 에러 없이 상수 비교가 된다. 대괄호도 식별자다.
 *
 * <p>ASE 고유 문법({@code *=} 외부조인 · 괄호 없는 잠금 힌트 · 괄호 인덱스 힌트 · {@code alias = expr})은
 * 열지 않는다. IQ 에도 일부가 옵션으로 남아 있지만 기본값이 아니고, 열면 그 낱말이 이 방언에서만
 * 별칭이나 컬럼으로 못 읽힌다.
 */
public final class SapIq extends Dialect {

    // START 는 TOP n START AT m 의 START — SQL Anywhere 예약어라 컬럼 이름으로 오지 않는다.
    private static final TokenizerConfig TOKENIZER = new TokenizerConfig(
            List.of(QuotePair.of('"'), new QuotePair('[', ']')),
            false,
            Keywords.plus("START", "TOP"));

    @Override
    public String token() {
        return "sap_iq";
    }

    @Override
    public TokenizerConfig tokenizerConfig() {
        return TOKENIZER;
    }

    /** {@code CURRENT DATE} · {@code CURRENT TIMESTAMP} 는 상수다 — 컬럼 CURRENT 에 별칭 DATE 가 아니다. */
    @Override
    public boolean spacedSpecialRegisters() {
        return true;
    }

    // 식별자는 DB 의 CASE 설정과 무관하게 대소문자를 가리지 않는다(CASE 는 문자열 비교만 바꾼다).
    // 인용한 식별자도 그렇지만 그쪽은 원문 그대로 둔다 — 같은 이름을 다르게 보는 쪽으로만 틀린다.
    @Override
    public Folding unquotedFolding() {
        return Folding.LOWER;
    }

    // SYS 소유의 행 하나짜리 테이블 — 한정 없이 어느 계정에서나 읽힌다.
    @Override
    protected Set<String> pseudoTables() {
        return Set.of("DUMMY");
    }
}
