package com.daquv.quvi.sqlast;

/**
 * 토큰의 갈래.
 *
 * <p>상류 sqlglot 은 예약어 하나마다 상수를 둬 500개가 넘는 enum 을 갖지만, 여기서는 예약어를
 * {@link #KEYWORD} 하나로 받고 파서가 {@code text} 로 가른다. 방언을 우리가 늘리기로 한 이상
 * 예약어 추가가 enum 확장이 아니라 <b>집합에 문자열 하나 넣기</b>여야 한다 —
 * 방언마다 예약어가 갈리는데 enum 은 방언별로 갈 수가 없다.
 */
public enum TokenType {
    IDENTIFIER,
    /** 인용부호로 감싼 식별자. 원문 인용 여부가 재생성과 대소문자 규칙을 가른다. */
    QUOTED_IDENTIFIER,
    KEYWORD,
    STRING,
    NUMBER,
    /** {@code :name} · {@code ?} · {@code $1} — 바인드 자리. */
    PARAMETER,
    /** 따옴표 없는 날짜·시각 값({@code 2024-01-15} · {@code 2024-01-15T10:00:00Z}) — 읽는 방언에서만 나온다. */
    TEMPORAL,

    L_PAREN, R_PAREN, L_BRACKET, R_BRACKET, L_BRACE, R_BRACE,
    COMMA, DOT, SEMICOLON, COLON,

    STAR, PLUS, DASH, SLASH, PERCENT,
    EQ, NEQ, LT, LTE, GT, GTE,
    /** {@code ||} — 연결. */
    DPIPE,
    /** {@code &&} — 방언마다 뜻이 갈린다(논리곱, 배열 겹침). */
    DAMP,
    /** {@code ::} — postgres 캐스트. */
    DCOLON,

    /** {@code ->} · {@code ->>} · {@code #>} · {@code #>>} — JSON 에서 꺼내기. */
    ARROW, DARROW, HASH_ARROW, HASH_DARROW,
    /** {@code ~} · {@code ~*} · {@code !~} · {@code !~*} — 정규식 대조. 방언마다 뜻이 갈린다. */
    TILDE, TILDE_STAR, NOT_TILDE, NOT_TILDE_STAR,
    /** {@code <=>} — null 을 값으로 보는 같음. */
    NULL_SAFE_EQ,
    /** {@code =>} — 이름 붙은 인자. */
    FAT_ARROW,
    /** {@code /*+ … *}{@code /} — 옵티마이저 힌트. 주석 모양이지만 버리면 계획이 바뀐다. */
    HINT,

    EOF
}
