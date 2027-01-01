package com.daquv.quvi.sqlast;

import com.daquv.quvi.sqlast.dialect.Dialect;

import java.util.List;

/** 진입점. */
public final class SqlAst {

    private SqlAst() {
    }

    /**
     * @throws ParseException 파싱 실패, 또는 문장이 하나가 아닐 때
     */
    public static Expression parseOne(String sql, Dialect dialect) {
        return parser(sql, dialect).parseOne();
    }

    public static List<Expression> parse(String sql, Dialect dialect) {
        return parser(sql, dialect).parse();
    }

    /**
     * 쓰기·정의·권한 문장까지 읽는다 — {@link Parser#parseStatements()}. 토큰화 실패({@link ParseException})만 던진다.
     */
    public static List<Expression> parseStatements(String sql, Dialect dialect) {
        return parser(sql, dialect).parseStatements();
    }

    private static Parser parser(String sql, Dialect dialect) {
        return dialect.parser(dialect.tokenizer(sql).tokenize());
    }
}
