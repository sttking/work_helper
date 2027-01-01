package com.daquv.quvi.service.sql.access;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.daquv.quvi.sqlast.dialect.Dialect;
import lombok.extern.slf4j.Slf4j;

/**
 * 셰이핑된 SQL 에 남은 {@code {{변수}}} 를 이번 요청의 속성으로 채운다.
 *
 * <p><b>채우는 것은 값뿐이고 판정은 하지 않는다</b> — 누가 어느 부서인지는 호출자가 정했고 여기는
 * 그 답을 SQL 리터럴로 적을 뿐이다.
 *
 * <p><b>계약</b>
 * <ul>
 *   <li>값은 개수와 무관하게 <b>쉼표로 이어 붙인 따옴표 리터럴</b>이다 — 하나여도 {@code 'A'},
 *       여럿이면 {@code 'A', 'B'}. 그래서 운영자는 {@code dept IN ({{depts}})} 한 모양으로 쓴다.</li>
 *   <li><b>빈 목록은 {@code NULL}</b> 이다. {@code IN ()} 은 SQL 이 깨지고 조건을 빼면 권한이 조용히
 *       열린다 — {@code IN (NULL)} 은 둘 다 아니다.</li>
 *   <li>속성이 안 실렸거나 값이 안전하게 적히지 않으면 <b>토큰을 그대로 남긴다</b>. 남은 토큰의
 *       처분은 filler 게이트가 정한다(fail-closed 또는 downstream filler 로 위임).</li>
 *   <li>따옴표 <b>안</b>의 {@code {{…}}} 는 건드리지 않는다 — 셰이핑 앞에서 심긴 암호화 토큰
 *       {@code '{{enc.정책명:값}}'} 이 이 모양과 겹친다.</li>
 *   <li>셰이핑된 SQL 은 <b>자리(slot)로만</b> 채운다 — 그 SQL 은 사람·agent 가 쓴 본문을 품고, 본문의
 *       리터럴·주석에 적힌 {@code {{…}}} 는 규칙의 자리가 아니다. 전체를 훑어 채우면 값이 리터럴·주석 한가운데
 *       끼어 문장이 깨지거나 값이 SQL 로 샌다.</li>
 * </ul>
 *
 * <p><b>함정 — 이스케이프는 여기 책임이다.</b> 값이 서명된 채 왔다는 것은 출처의 보증이지 내용의
 * 보증이 아니다. 리터럴은 실행 대상 방언의 규칙으로 적고({@link Dialect#untrustedStringLiteral}), 그 방언에서
 * 리터럴 밖으로 샐 수 있는 값은 <b>채우지 않는다</b> — 못 채운 것으로 친다.
 */
@Slf4j
public final class PlaceholderFiller {

    private static final Pattern PLACEHOLDER =
            Pattern.compile("\\{\\{\\s*(" + RequestAttributes.NAME + ")\\s*\\}\\}");

    private PlaceholderFiller() {}

    /**
     * @param sql       채운 SQL — 채울 것이 없으면 입력 그대로
     * @param remaining 여전히 남은 토큰(등장 순서, 중복 제거)
     * @param filled    실제로 채운 placeholder 이름들 — 로그용이고 <b>값은 담지 않는다</b>
     */
    public record Filled(String sql, List<String> remaining, List<String> filled) {

        public Filled {
            remaining = List.copyOf(remaining);
            filled = List.copyOf(filled);
        }
    }

    /** @param dialect SQL 이 실행될 방언 — 리터럴 이스케이프가 방언마다 다르다 */
    public static Filled fill(String sql, RequestAttributes attributes, Dialect dialect) {
        return fill(sql, attributes, List.of(), dialect);
    }

    /**
     * 텍스트 전체가 규칙 조각일 때 — 따옴표 밖의 토큰이 모두 자리다.
     *
     * @param untouched 값으로 채우지 않고 남길 토큰({@code {{…}}} 원문) — 남은 토큰으로 센다
     */
    public static Filled fill(String sql, RequestAttributes attributes, Collection<String> untouched,
                              Dialect dialect) {
        return fill(sql, attributes, untouched, sql == null ? List.of() : slots(sql, 0, sql.length()), dialect);
    }

    /**
     * {@code slots} 에서 시작하는 토큰만 채우고 남은 것으로 센다. 그 밖의 {@code {{…}}} 는 글자 그대로 둔다.
     *
     * @param slots {@code sql} 안의 시작 위치, 오름차순 — 셰이핑된 SQL 이면 셰이핑이 넣은 자리
     *              ({@link AccessShaper.ShapeResult#getPlaceholderSlots()})
     */
    public static Filled fill(String sql, RequestAttributes attributes, Collection<String> untouched,
                              List<Integer> slots, Dialect dialect) {
        if (sql == null || sql.isBlank()) {
            return new Filled(sql, List.of(), List.of());
        }
        RequestAttributes attrs = attributes != null ? attributes : RequestAttributes.empty();
        List<String> remaining = new ArrayList<>();
        List<String> filled = new ArrayList<>();
        Matcher matcher = PLACEHOLDER.matcher(sql);
        StringBuilder out = new StringBuilder();
        int cursor = 0;
        for (int slot : slots) {
            if (slot < cursor || slot >= sql.length() || !matcher.region(slot, sql.length()).lookingAt()) {
                continue;
            }
            String token = matcher.group();
            String rendered = untouched.contains(token) ? null : render(attrs.values(matcher.group(1)), dialect);
            out.append(sql, cursor, slot);
            if (rendered == null) {
                if (!remaining.contains(token)) {
                    remaining.add(token);
                }
                out.append(token);
            } else {
                if (!filled.contains(matcher.group(1))) {
                    filled.add(matcher.group(1));
                }
                out.append(rendered);
            }
            cursor = matcher.end();
        }
        out.append(sql, cursor, sql.length());
        return new Filled(out.toString(), remaining, filled);
    }

    /** {@code sql} 의 [from, to) 안에서 따옴표 밖 토큰의 시작 위치들, 오름차순. */
    static List<Integer> slots(String sql, int from, int to) {
        List<Integer> out = new ArrayList<>();
        Matcher matcher = PLACEHOLDER.matcher(sql).region(from, to);
        while (matcher.find()) {
            if (matcher.start() > 0 && sql.charAt(matcher.start() - 1) == '\'') {
                continue;
            }
            out.add(matcher.start());
        }
        return out;
    }

    /** {@code slots} 에서 시작하는 토큰들(등장 순서, 중복 제거). */
    static List<String> tokens(String sql, List<Integer> slots) {
        List<String> out = new ArrayList<>();
        Matcher matcher = PLACEHOLDER.matcher(sql);
        for (int slot : slots) {
            if (matcher.region(slot, sql.length()).lookingAt() && !out.contains(matcher.group())) {
                out.add(matcher.group());
            }
        }
        return out;
    }

    /** 채울 수 없으면 {@code null} — 속성이 안 왔거나 값을 안전하게 적을 수 없다. */
    private static String render(List<String> values, Dialect dialect) {
        if (values == null) {
            return null;
        }
        if (values.isEmpty()) {
            return "NULL";
        }
        StringBuilder out = new StringBuilder();
        for (String value : values) {
            String literal = dialect.untrustedStringLiteral(value);
            if (literal == null) {
                log.warn("권한 속성 값에 SQL 로 안전하게 적을 수 없는 글자가 있어 채우지 않는다 "
                        + "(길이 {})", value == null ? 0 : value.length());
                return null;
            }
            if (out.length() > 0) {
                out.append(", ");
            }
            out.append(literal);
        }
        return out.toString();
    }

    /**
     * 어느 방언에서도 리터럴로 적을 수 있는 값인가 — 역슬래시·제어문자가 없다. 실행 방언을 아직 모르는 자리(속성 저장)가
     * 쓴다. 방언을 알면 {@link Dialect#untrustedStringLiteral} 이 그 방언의 판정이다.
     */
    public static boolean safe(String value) {
        if (value == null) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' || Character.isISOControl(c)) {
                return false;
            }
        }
        return true;
    }
}
