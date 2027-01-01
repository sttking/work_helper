package com.daquv.quvi.sqlast;

import com.daquv.quvi.sqlast.TokenizerConfig.QuotePair;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SQL 문자열 → 토큰. 주석은 버린다.
 *
 * <p><b>계약</b>: 토큰의 {@code text} 는 원문 그대로이고 {@code [start, end)} 는 원문 오프셋이라,
 * 토큰열만으로 원문의 어느 구간이든 되짚을 수 있다. 이 성질이 없으면 재작성을 텍스트 span 편집으로
 * 내릴 수 없다.
 *
 * <p>스레드 안전하지 않다 — 한 번 쓰고 버린다.
 */
public final class Tokenizer {

    private final TokenizerConfig config;
    private final String sql;
    private int pos;
    private int line = 1;
    private int col = 1;

    public Tokenizer(TokenizerConfig config, String sql) {
        this.config = config;
        this.sql = sql;
    }

    public List<Token> tokenize() {
        List<Token> tokens = new ArrayList<>();
        while (true) {
            Token token = next();
            tokens.add(token);
            if (token.type() == TokenType.EOF) {
                return tokens;
            }
        }
    }

    private Token next() {
        skipTrivia();
        if (pos >= sql.length()) {
            return make(TokenType.EOF, pos, pos);
        }
        int start = pos;
        int startLine = line;
        int startCol = col;
        char c = sql.charAt(pos);

        for (QuotePair quote : config.identifierQuotes()) {
            if (c == quote.open() && !(quote.open() == '"' && config.doubleQuotedString())) {
                return quoted(TokenType.QUOTED_IDENTIFIER, quote, config.backslashEscapes(), startLine, startCol);
            }
        }
        if (c == '\'' || (c == '"' && config.doubleQuotedString())) {
            if (config.tripleQuotedStrings() && peek(1) == c && peek(2) == c) {
                return tripleQuoted(c, startLine, startCol);
            }
            return quoted(TokenType.STRING, QuotePair.of(c), config.backslashEscapes(), startLine, startCol);
        }
        if (config.unquotedTemporals() && Character.isDigit(c)) {
            Token temporal = temporal(startLine, startCol);
            if (temporal != null) {
                return temporal;
            }
        }
        if (Character.isDigit(c) || (c == '.' && pos + 1 < sql.length() && Character.isDigit(sql.charAt(pos + 1)))) {
            return number(startLine, startCol);
        }
        // `#` 가 주석이 아닌 방언에서 `#` 는 워드 시작 문자다(tsql `#tmp`). `#>`·`#>>` 를 여기서 안 가르면 이름 하나로 읽힌다.
        if (isWordStart(c) && !(c == '#' && peek(1) == '>')) {
            if (c == 'q' || c == 'Q') {
                Token alternative = alternativeQuoted(startLine, startCol);
                if (alternative != null) {
                    return alternative;
                }
            }
            Token prefixed = prefixedString(startLine, startCol);
            if (prefixed != null) {
                return prefixed;
            }
            return word(startLine, startCol);
        }
        if (c == ':' && peek(1) == ':') {
            advance(2);
            return new Token(TokenType.DCOLON, "::", startLine, startCol, start, pos);
        }
        if (c == ':' && isWordStart(peek(1))) {
            advance(1);
            while (pos < sql.length() && isWordPart(sql.charAt(pos))) {
                advance(1);
            }
            return new Token(TokenType.PARAMETER, sql.substring(start, pos), startLine, startCol, start, pos);
        }
        if (c == '$' && Character.isDigit(peek(1))) {
            advance(1);
            while (pos < sql.length() && Character.isDigit(sql.charAt(pos))) {
                advance(1);
            }
            return new Token(TokenType.PARAMETER, sql.substring(start, pos), startLine, startCol, start, pos);
        }
        if (c == '?') {
            advance(1);
            return new Token(TokenType.PARAMETER, "?", startLine, startCol, start, pos);
        }

        if (c == '/' && peek(1) == '*' && peek(2) == '+') {
            return hint(startLine, startCol);
        }
        TokenType three = threeCharOperator(c, peek(1), peek(2));
        if (three != null) {
            advance(3);
            return new Token(three, sql.substring(start, pos), startLine, startCol, start, pos);
        }
        TokenType two = twoCharOperator(c, peek(1));
        if (two != null) {
            advance(2);
            return new Token(two, sql.substring(start, pos), startLine, startCol, start, pos);
        }
        TokenType one = oneCharToken(c);
        if (one == null) {
            throw new ParseException("인식할 수 없는 문자 '" + c + "'", startLine, startCol);
        }
        advance(1);
        return new Token(one, sql.substring(start, pos), startLine, startCol, start, pos);
    }

    // ── 조각들 ────────────────────────────────────────────────────────

    private Token quoted(TokenType type, QuotePair quote, boolean backslashEscapes, int startLine, int startCol) {
        int start = pos;
        advance(1);
        while (true) {
            if (pos >= sql.length()) {
                throw new ParseException("닫히지 않은 " + quote.open() + " 인용", startLine, startCol);
            }
            char c = sql.charAt(pos);
            // 닫는 부호를 두 번 쓰면 이스케이프다 ('' 와 ""). 여는 부호와 닫는 부호가 다른
            // 대괄호 식별자([a]]b])에도 같은 규칙이 선다. GoogleSQL 에서는 아니다 — `a``b` 는 `a` 와 `b` 둘이라,
            // 하나로 읽으면 DB 가 읽는 테이블 `a` 를 못 본다.
            if (c == quote.close()) {
                if (peek(1) == quote.close() && !config.backslashOnlyEscapes()) {
                    advance(2);
                    continue;
                }
                advance(1);
                return new Token(type, sql.substring(start, pos), startLine, startCol, start, pos);
            }
            if (c == '\\' && backslashEscapes && (type == TokenType.STRING || config.backslashOnlyEscapes())
                    && pos + 1 < sql.length()) {
                advance(2);
                continue;
            }
            advance(1);
        }
    }

    /** {@code '''…'''} — 따옴표 한두 개와 줄바꿈은 글자다. 백슬래시는 여전히 다음 글자를 묶는다. */
    private Token tripleQuoted(char quote, int startLine, int startCol) {
        int start = pos;
        advance(3);
        while (pos < sql.length()) {
            char c = sql.charAt(pos);
            if (c == '\\' && config.backslashEscapes() && pos + 1 < sql.length()) {
                advance(2);
            } else if (c == quote && peek(1) == quote && peek(2) == quote) {
                advance(3);
                return new Token(TokenType.STRING, sql.substring(start, pos), startLine, startCol, start, pos);
            } else {
                advance(1);
            }
        }
        throw new ParseException("닫히지 않은 " + quote + quote + quote + " 인용", startLine, startCol);
    }

    /**
     * Oracle 대체 인용 {@code q'[it''s]'} — 여는 구분자가 임의라 닫는 것도 그 짝이다.
     * 이 형태를 모르면 {@code q} 가 이름으로 읽히고 뒤의 홑따옴표부터 문자열이 어긋난다.
     *
     * @return {@code q'} 로 시작하지 않으면 {@code null} — 그때는 평범한 이름이다.
     */
    private Token alternativeQuoted(int startLine, int startCol) {
        if (peek(1) != '\'' || pos + 2 >= sql.length()) {
            return null;
        }
        int start = pos;
        char open = sql.charAt(pos + 2);
        char close = switch (open) {
            case '[' -> ']';
            case '(' -> ')';
            case '{' -> '}';
            case '<' -> '>';
            default -> open;
        };
        advance(3);
        while (pos < sql.length()) {
            if (sql.charAt(pos) == close && peek(1) == '\'') {
                advance(2);
                return new Token(TokenType.STRING, sql.substring(start, pos), startLine, startCol, start, pos);
            }
            advance(1);
        }
        throw new ParseException("닫히지 않은 q'" + open + " 인용", startLine, startCol);
    }

    /**
     * {@code r'…'} · {@code b'…'} · {@code E'…'} — 이스케이프를 다루는 방식이 다른 문자열. 접두를 이름으로
     * 읽으면 뒤의 따옴표부터 문자열 경계가 통째로 밀린다.
     *
     * @return 접두 문자열이 아니면 {@code null}
     */
    private Token prefixedString(int startLine, int startCol) {
        char c = sql.charAt(pos);
        boolean escape = config.escapeStrings() && (c == 'e' || c == 'E');
        if ("rRbB".indexOf(c) < 0 && !escape) {
            return null;
        }
        char quote = peek(1);
        if (quote != '\'' && !(quote == '"' && config.doubleQuotedString())) {
            return null;
        }
        int start = pos;
        advance(1);
        Token body = config.tripleQuotedStrings() && peek(1) == quote && peek(2) == quote
                ? tripleQuoted(quote, startLine, startCol)
                : quoted(TokenType.STRING, QuotePair.of(quote), escape || config.backslashEscapes(),
                        startLine, startCol);
        return new Token(TokenType.STRING, sql.substring(start, body.end()),
                startLine, startCol, start, body.end());
    }

    /** {@code /*+ … *}{@code /} 통째로 토큰 하나. 안쪽은 파서가 읽는다. */
    private Token hint(int startLine, int startCol) {
        int start = pos;
        advance(3);
        while (pos < sql.length()) {
            if (sql.charAt(pos) == '*' && peek(1) == '/') {
                advance(2);
                return new Token(TokenType.HINT, sql.substring(start, pos), startLine, startCol, start, pos);
            }
            advance(1);
        }
        throw new ParseException("닫히지 않은 힌트 주석", startLine, startCol);
    }

    private Token number(int startLine, int startCol) {
        int start = pos;
        boolean seenDot = false;
        boolean seenExp = false;
        while (pos < sql.length()) {
            char c = sql.charAt(pos);
            if (Character.isDigit(c)) {
                advance(1);
            } else if (c == '.' && !seenDot && !seenExp) {
                seenDot = true;
                advance(1);
            } else if ((c == 'e' || c == 'E') && !seenExp && pos + 1 < sql.length()
                    && (Character.isDigit(peek(1)) || ((peek(1) == '+' || peek(1) == '-') && Character.isDigit(peek(2))))) {
                seenExp = true;
                advance(peek(1) == '+' || peek(1) == '-' ? 2 : 1);
            } else {
                break;
            }
        }
        return new Token(TokenType.NUMBER, sql.substring(start, pos), startLine, startCol, start, pos);
    }

    /**
     * {@code YYYY-MM-DD}, 뒤에 {@code Thh:mm:ss[.fff](Z|±hh:mm|±hhmm)} 이 붙을 수 있다. 시각을 쓰면 시간대도 써야 한다 —
     * 시간대 없는 시각은 SOQL 이 받지 않으므로 거기서 멈추면 남은 글이 이름으로 읽혀 문장째 거절된다.
     *
     * @return 그 모양이 아니면 {@code null} — 그때는 평범한 숫자다
     */
    private Token temporal(int startLine, int startCol) {
        Matcher matcher = TEMPORAL.matcher(sql).region(pos, sql.length());
        if (!matcher.lookingAt()) {
            return null;
        }
        int start = pos;
        advance(matcher.end() - pos);
        return new Token(TokenType.TEMPORAL, sql.substring(start, pos), startLine, startCol, start, pos);
    }

    // 뒤가 이름 글자로 이어지면 날짜가 아니다(2024-01-15abc) — 경계를 두지 않으면 이름 앞부분을 값으로 떼어 간다.
    private static final Pattern TEMPORAL = Pattern.compile(
            "\\d{4}-\\d{2}-\\d{2}(?:T\\d{2}:\\d{2}:\\d{2}(?:\\.\\d{1,9})?(?:Z|[+-]\\d{2}:?\\d{2}))?(?![\\w$])");

    private Token word(int startLine, int startCol) {
        int start = pos;
        // Oracle 은 이름 안에 `#` 를 허용하고(`emp#`) postgres 는 `#>` 로 JSON 을 꺼낸다.
        // 뒤에 `>` 가 오는 `#` 만 이름에서 뗀다 — 두 방언이 같은 글자를 다르게 쓴다.
        while (pos < sql.length() && isWordPart(sql.charAt(pos))
                && !(sql.charAt(pos) == '#' && peek(1) == '>')) {
            advance(1);
        }
        String text = sql.substring(start, pos);
        TokenType type = config.keywords().contains(text.toUpperCase(Locale.ROOT)) ? TokenType.KEYWORD : TokenType.IDENTIFIER;
        return new Token(type, text, startLine, startCol, start, pos);
    }

    private void skipTrivia() {
        while (pos < sql.length()) {
            char c = sql.charAt(pos);
            if (Character.isWhitespace(c)) {
                advance(1);
            } else if ((c == '-' && peek(1) == '-'
                    && !(config.dashCommentNeedsSpace() && !isDashCommentGap(peek(2))))
                    || (c == '#' && config.hashLineComment())) {
                while (pos < sql.length() && sql.charAt(pos) != '\n'
                        && !(config.crEndsLineComment() && sql.charAt(pos) == '\r')) {
                    advance(1);
                }
            } else if (c == '/' && peek(1) == '*' && peek(2) == '+') {
                // `/*+ … */` 는 모양만 주석이고 실행 계획을 바꾼다. 버리면 재생성이 힌트 없는
                // 질의를 낸다 — 에러 없이 다른 계획으로 돈다.
                return;
            } else if (c == '/' && peek(1) == '*') {
                // 겹치는 방언(`/* a /* b */ c */`)에서는 깊이를 센다 — 안 세면 안쪽 닫음에서 빠져나와 남은 본문을 SQL 로
                // 읽는다. 겹치지 않는 방언에서 세면 반대로 DB 가 실행할 글을 주석으로 삼킨다(TokenizerConfig).
                advance(2);
                int depth = 1;
                while (pos < sql.length() && depth > 0) {
                    if (config.nestedComments() && sql.charAt(pos) == '/' && peek(1) == '*') {
                        depth++;
                        advance(2);
                    } else if (sql.charAt(pos) == '*' && peek(1) == '/') {
                        depth--;
                        advance(2);
                    } else {
                        advance(1);
                    }
                }
            } else {
                return;
            }
        }
    }

    // MySQL 은 `--` 뒤에 공백·제어 문자(또는 입력 끝)가 와야 주석으로 읽는다. 아니면 빼기 둘이라 그 뒤 글도 실행된다.
    private static boolean isDashCommentGap(char next) {
        return Character.isWhitespace(next) || Character.isISOControl(next);
    }

    private static TokenType threeCharOperator(char a, char b, char c) {
        if (a == '<' && b == '=' && c == '>') return TokenType.NULL_SAFE_EQ;
        if (a == '-' && b == '>' && c == '>') return TokenType.DARROW;
        if (a == '#' && b == '>' && c == '>') return TokenType.HASH_DARROW;
        if (a == '!' && b == '~' && c == '*') return TokenType.NOT_TILDE_STAR;
        return null;
    }

    private static TokenType twoCharOperator(char a, char b) {
        if (a == '=' && b == '>') return TokenType.FAT_ARROW;
        if (a == '-' && b == '>') return TokenType.ARROW;
        if (a == '#' && b == '>') return TokenType.HASH_ARROW;
        if (a == '~' && b == '*') return TokenType.TILDE_STAR;
        if (a == '!' && b == '~') return TokenType.NOT_TILDE;
        if (a == '<' && b == '>') return TokenType.NEQ;
        if (a == '!' && b == '=') return TokenType.NEQ;
        if (a == '<' && b == '=') return TokenType.LTE;
        if (a == '>' && b == '=') return TokenType.GTE;
        if (a == '|' && b == '|') return TokenType.DPIPE;
        if (a == '&' && b == '&') return TokenType.DAMP;
        return null;
    }

    private static TokenType oneCharToken(char c) {
        return switch (c) {
            case '(' -> TokenType.L_PAREN;
            case ')' -> TokenType.R_PAREN;
            case '[' -> TokenType.L_BRACKET;
            case ']' -> TokenType.R_BRACKET;
            case '{' -> TokenType.L_BRACE;
            case '}' -> TokenType.R_BRACE;
            case ',' -> TokenType.COMMA;
            case '.' -> TokenType.DOT;
            case ';' -> TokenType.SEMICOLON;
            case ':' -> TokenType.COLON;
            case '*' -> TokenType.STAR;
            case '+' -> TokenType.PLUS;
            case '-' -> TokenType.DASH;
            case '/' -> TokenType.SLASH;
            case '%' -> TokenType.PERCENT;
            case '=' -> TokenType.EQ;
            case '<' -> TokenType.LT;
            case '>' -> TokenType.GT;
            case '~' -> TokenType.TILDE;
            default -> null;
        };
    }

    private boolean isWordStart(char c) {
        return Character.isLetter(c) || c == '_' || (c == '#' && !config.hashLineComment()) || c == '@' || c > 127;
    }

    private boolean isWordPart(char c) {
        return isWordStart(c) || Character.isDigit(c) || c == '$';
    }

    private char peek(int ahead) {
        int at = pos + ahead;
        return at < sql.length() ? sql.charAt(at) : '\0';
    }

    private void advance(int count) {
        for (int i = 0; i < count && pos < sql.length(); i++) {
            if (sql.charAt(pos) == '\n') {
                line++;
                col = 1;
            } else {
                col++;
            }
            pos++;
        }
    }

    private Token make(TokenType type, int start, int end) {
        return new Token(type, "", line, col, start, end);
    }
}
