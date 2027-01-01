package com.daquv.quvi.sqlast.dialect;

import com.daquv.quvi.sqlast.TokenizerConfig;
import com.daquv.quvi.sqlast.TokenizerConfig.QuotePair;

import java.util.List;
import java.util.Set;

/**
 * CUBRID. MySQL 문법 위에 Oracle 표면이 얹힌 하이브리드라 <b>어느 쪽에도 붙이지 않는다</b> —
 * {@code mysql} 로 읽으면 {@code CONNECT BY}·{@code MINUS} 가 그 자리에서 거절되고, {@code oracle}
 * 로 읽으면 {@code LIMIT 5, 10}·{@code <=>}·{@code SEPARATOR} 가 거절된다. 둘 다 실제로 쓰이는
 * 문법이라 부모를 고르는 일 자체가 절반을 버리는 선택이 된다.
 *
 * <p>식별자 인용이 <b>셋 다</b> 열려 있다({@code `…`} · {@code "…"} · {@code [ … ]}). MySQL 과
 * 달리 {@code "…"} 가 문자열이 아니라 식별자인데({@code ansi_quotes} 기본 yes), 문자열로 읽으면
 * {@code WHERE "col" = 'x'} 가 에러 없이 상수 비교가 된다.
 */
public final class Cubrid extends Dialect {

    // Oracle 쪽(계층 질의·MINUS)과 MySQL 쪽(정규식·인덱스 힌트·GROUP_CONCAT)을 함께 예약한다.
    // Oracle 의 KEEP·APPLY 와 MySQL 의 SQL_CALC_FOUND_ROWS·STRAIGHT_JOIN 은 CUBRID 에 없어 뺀다 —
    // 없는 단어를 예약하면 그 이름의 컬럼이 이 방언에서만 못 읽힌다.
    private static final TokenizerConfig TOKENIZER = new TokenizerConfig(
            List.of(QuotePair.of('`'), QuotePair.of('"'), new QuotePair('[', ']')),
            false,
            Keywords.plus("CONNECT", "CONNECT_BY_ROOT", "DIV", "FORCE", "IGNORE", "MINUS", "NOCYCLE",
                    "PRIOR", "REGEXP", "RLIKE", "SEPARATOR", "SIBLINGS", "START", "USE", "XOR"));

    // 계층 질의의 Oracle 쪽 표면. ROWID 는 CUBRID 에 없다.
    private static final Set<String> PSEUDO_COLUMNS = Set.of(
            "ROWNUM", "LEVEL", "CONNECT_BY_ISLEAF", "CONNECT_BY_ISCYCLE");

    @Override
    public String token() {
        return "cubrid";
    }

    @Override
    public TokenizerConfig tokenizerConfig() {
        return TOKENIZER;
    }

    /**
     * {@code pipes_as_concat} 기본값이 yes 라 {@code ||} 는 연결이다 — 같은 글자를 논리합으로 읽는
     * MySQL 과 갈리는 자리라, 부모를 물려받은 값이 아니라 이 방언의 결정으로 적는다.
     */
    @Override
    public boolean pipesAsConcat() {
        return true;
    }

    /** 인용하지 않은 식별자를 소문자로 접는다 — 카탈로그({@code db_class.class_name})가 그 형태로 든다. */
    @Override
    public Folding unquotedFolding() {
        return Folding.LOWER;
    }

    @Override
    protected Set<String> pseudoColumns() {
        return PSEUDO_COLUMNS;
    }

    // db_root 는 행 하나짜리 시스템 클래스, dual 은 Oracle 쪽 표면이다.
    @Override
    protected Set<String> pseudoTables() {
        return Set.of("DB_ROOT", "DUAL");
    }
}
