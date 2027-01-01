package com.daquv.quvi.sqlast;

import java.util.List;
import java.util.Set;

/**
 * 방언이 토크나이저에 주는 것. 방언 하나를 늘리는 비용이 이 레코드 한 줄이어야 한다.
 *
 * @param identifierQuotes 식별자 인용 쌍. postgres 는 {@code "…"} 하나, tsql 은 {@code [ … ]} 를
 *                         더 갖는다. <b>Sybase ASE 는 {@code quoted_identifier} 설정에 따라
 *                         {@code "…"} 가 식별자가 아니라 문자열 리터럴이다</b> — 그래서 이 값과
 *                         {@code doubleQuotedString} 이 서로 배타적으로 움직인다.
 * @param doubleQuotedString {@code "…"} 를 문자열 리터럴로 읽는다. 켜면 {@code identifierQuotes}
 *                         에서 {@code "} 를 빼야 한다 — 둘 다 켜면 앞의 규칙이 이긴다.
 * @param keywords         예약어 집합. 대문자로 담는다.
 * @param backslashEscapes 문자열 리터럴({@code '…'}, 그리고 {@code doubleQuotedString} 이면 {@code "…"}) 안의
 *                         백슬래시가 다음 글자를 이스케이프한다(MySQL 계열). 표준 SQL 과
 *                         PostgreSQL·Oracle·SQL Server 등은 백슬래시를 글자로 읽는다.
 * @param nestedComments   블록 주석이 겹친다({@code /* a /* b *}{@code / c *}{@code /}). PostgreSQL·SQL Server 등만
 *                         그렇다.
 * @param escapeStrings    {@code E'…'} 안에서만 백슬래시가 이스케이프다(PostgreSQL 계열). {@code backslashEscapes}
 *                         가 꺼져 있어도 이 접두가 붙은 문자열은 그렇게 읽는다.
 * @param dashCommentNeedsSpace {@code --} 뒤에 공백·제어 문자(또는 입력 끝)가 올 때만 줄 주석이다(MySQL 계열).
 *                         그 외 방언은 {@code --} 가 곧 주석이다.
 * @param hashLineComment  {@code #} 가 줄 주석을 연다(MySQL·BigQuery). 끄면 {@code #} 는 이름의 글자다(tsql
 *                         {@code #tmp}, Oracle {@code emp#}). <b>아래 함정의 예외</b>다 — 주석인 방언에서 끄면
 *                         {@code secret#x} 가 이름 하나로 읽혀 DB 가 실제로 읽는 {@code secret} 을 아무도 못 본다.
 * @param backslashOnlyEscapes 인용 안의 이스케이프가 백슬래시뿐이다(GoogleSQL). 닫는 부호를 겹쳐 쓴 것은 이스케이프가
 *                         아니라 인용의 끝과 다음 인용의 시작이고, 식별자 인용 안에서도 백슬래시가 이스케이프다.
 * @param tripleQuotedStrings {@code '''…'''}·{@code """…"""} 가 줄바꿈을 품는 문자열이다(BigQuery).
 * @param crEndsLineComment 줄 주석이 {@code \n} 뿐 아니라 {@code \r} 에서도 닫힌다(PostgreSQL·DuckDB). 이것도
 *                         <b>함정의 예외</b>다 — 어느 쪽으로 틀려도 숨는다. 꺼야 할 방언(MySQL·SQLite)에서 켜면
 *                         {@code -- \r} 뒤 DB 에겐 주석인 {@code '} 가 문자열을 열어, 다음 줄에서 DB 가 실행할
 *                         {@code UNION} 을 문자열 안으로 숨긴다. 그래서 DB 가 확인된 방언에서만 켠다.
 * @param unquotedTemporals 따옴표 없는 {@code 2024-01-15} · {@code 2024-01-15T10:00:00Z} 가 날짜·시각 값 하나다(SOQL).
 *                         끄면 {@code 2024 - 1 - 15} 뺄셈으로 읽힌다.
 *
 * <p>함정: 이 값들은 <b>DB 가 실제로 그렇게 읽는 방언에서만</b> 켠다. DB 는 안 그런데 켜면 DB 가 실행할 글이 문자열·주석
 * 안으로 숨어 읽기 전용 판정과 Access Rule 이 그 글을 못 본다. 반대로 꺼 두면 숨은 것이 드러나는 쪽이라(문장이 둘로
 * 보여 거부된다) 모르면 끈다 — 3인자 생성자가 그 기본이다.
 */
public record TokenizerConfig(
        List<QuotePair> identifierQuotes,
        boolean doubleQuotedString,
        Set<String> keywords,
        boolean backslashEscapes,
        boolean nestedComments,
        boolean escapeStrings,
        boolean dashCommentNeedsSpace,
        boolean hashLineComment,
        boolean backslashOnlyEscapes,
        boolean tripleQuotedStrings,
        boolean crEndsLineComment,
        boolean unquotedTemporals) {

    public TokenizerConfig(List<QuotePair> identifierQuotes, boolean doubleQuotedString, Set<String> keywords) {
        this(identifierQuotes, doubleQuotedString, keywords, false, false, false, false);
    }

    public TokenizerConfig(List<QuotePair> identifierQuotes, boolean doubleQuotedString, Set<String> keywords,
                           boolean backslashEscapes, boolean nestedComments) {
        this(identifierQuotes, doubleQuotedString, keywords, backslashEscapes, nestedComments, false, false);
    }

    public TokenizerConfig(List<QuotePair> identifierQuotes, boolean doubleQuotedString, Set<String> keywords,
                           boolean backslashEscapes, boolean nestedComments, boolean escapeStrings,
                           boolean dashCommentNeedsSpace) {
        this(identifierQuotes, doubleQuotedString, keywords, backslashEscapes, nestedComments, escapeStrings,
                dashCommentNeedsSpace, false, false, false);
    }

    public TokenizerConfig(List<QuotePair> identifierQuotes, boolean doubleQuotedString, Set<String> keywords,
                           boolean backslashEscapes, boolean nestedComments, boolean escapeStrings,
                           boolean dashCommentNeedsSpace, boolean hashLineComment, boolean backslashOnlyEscapes,
                           boolean tripleQuotedStrings) {
        this(identifierQuotes, doubleQuotedString, keywords, backslashEscapes, nestedComments, escapeStrings,
                dashCommentNeedsSpace, hashLineComment, backslashOnlyEscapes, tripleQuotedStrings, false);
    }

    public TokenizerConfig(List<QuotePair> identifierQuotes, boolean doubleQuotedString, Set<String> keywords,
                           boolean backslashEscapes, boolean nestedComments, boolean escapeStrings,
                           boolean dashCommentNeedsSpace, boolean hashLineComment, boolean backslashOnlyEscapes,
                           boolean tripleQuotedStrings, boolean crEndsLineComment) {
        this(identifierQuotes, doubleQuotedString, keywords, backslashEscapes, nestedComments, escapeStrings,
                dashCommentNeedsSpace, hashLineComment, backslashOnlyEscapes, tripleQuotedStrings, crEndsLineComment,
                false);
    }

    /**
     * 이 접두({@code null} 이면 없음)를 단 문자열 리터럴 안에서 역슬래시가 다음 글자와 짝을 이루는가. 토크나이저가 경계를 읽는
     * 규칙과 같아야 한다 — 값을 벗기는 쪽과 다시 쓰는 쪽이 이것으로 짝을 맞춘다.
     */
    public boolean backslashEscapesIn(String prefix) {
        return backslashEscapes || escapeStrings && "e".equalsIgnoreCase(prefix);
    }

    public record QuotePair(char open, char close) {
        public static QuotePair of(char both) {
            return new QuotePair(both, both);
        }
    }
}
