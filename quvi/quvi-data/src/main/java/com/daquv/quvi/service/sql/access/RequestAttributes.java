package com.daquv.quvi.service.sql.access;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import com.daquv.quvi.util.Hashes;

/**
 * 이번 요청이 신원과 함께 실어 온 이름-값 묶음 — Access Rule 의 {@code {{변수}}} 를 채우는 재료다.
 *
 * <p><b>요청 스코프로만 산다.</b> 어디에도 영속되지 않고, 담아 둔 객체(agent 상태 등)의 수명이
 * 곧 그 값의 수명이다.
 *
 * <p><b>계약</b>
 * <ul>
 *   <li>이름 비교는 <b>구분자를 떼고 대소문자를 무시</b>한다 — {@code deptCd}·{@code dept_cd}·
 *       {@code DeptCd} 가 한 키다. 이름에 의미를 부여하는 것이 아니라 표기만 흡수한다.</li>
 *   <li>값은 항상 목록이다. 하나짜리도 목록이고, 빈 목록과 <b>없음</b>은 다르다 — 빈 목록은
 *       "이 사람에게 해당 값이 하나도 없다"이고, 없음은 "이 요청이 그 이름을 안 실어 왔다"다.
 *       전자는 0행을 만들고 후자는 fail-closed 다.</li>
 *   <li>정규화 후 두 이름이 한 키로 접히면 <b>둘 다 버린다</b>. 우선순위를 두면 틀린 값이 조용히
 *       이기고, 이 domain 에서 틀리는 방향은 더 많이 보이는 쪽일 수 있다. 원래 이 겹침은 매핑을
 *       저장하는 시점에 거부되므로 여기까지 오는 것은 설정 밖에서 실린 값뿐이다.</li>
 * </ul>
 */
public final class RequestAttributes {

    /**
     * placeholder 이름의 문법(정규식 조각) — 규칙의 {@code {{변수}}} 를 읽는 모든 곳이 이것을 쓴다.
     *
     * <p>{@link #normalize} 가 접는 표기를 규칙 쪽도 받아야 한다 — 글자는 영문 밖의 것도 남고 구분자는 떼어지는데,
     * 여기서 그 표기를 안 받으면 들어오는 쪽에서 붙는 이름이 규칙 쪽에서는 자리로 읽히지 않는다. 한 곳만 넓히면
     * 수집과 치환이 갈린다.
     */
    public static final String NAME = "[\\p{L}\\p{Nd}_.:\\-]+";

    private static final RequestAttributes EMPTY = new RequestAttributes(Map.of(), Set.of());

    /** 정규화 키 → 값 목록. */
    private final Map<String, List<String>> values;

    /** 실려 온 그대로의 이름(표시·로그용). */
    private final Set<String> names;

    private RequestAttributes(Map<String, List<String>> values, Set<String> names) {
        this.values = values;
        this.names = names;
    }

    public static RequestAttributes empty() {
        return EMPTY;
    }

    /**
     * 실려 온 map 을 정규화해 담는다. 값은 스칼라(문자열·숫자·불리언)이거나 그것들의 목록이다.
     * {@code null} 값은 빈 목록으로 읽는다 — 이름은 왔고 해당 값이 없다는 뜻이다.
     */
    public static RequestAttributes of(Map<String, ?> raw) {
        if (raw == null || raw.isEmpty()) {
            return EMPTY;
        }
        Map<String, List<String>> byKey = new LinkedHashMap<>();
        Map<String, String> firstNameOf = new LinkedHashMap<>();
        Set<String> collided = new LinkedHashSet<>();
        Set<String> names = new LinkedHashSet<>();
        for (Map.Entry<String, ?> entry : raw.entrySet()) {
            String name = entry.getKey();
            if (name == null || name.isBlank()) {
                continue;
            }
            String key = normalize(name);
            if (key.isEmpty()) {
                continue;
            }
            if (byKey.containsKey(key) && !name.equals(firstNameOf.get(key))) {
                collided.add(key);
                continue;
            }
            firstNameOf.put(key, name);
            names.add(name);
            byKey.put(key, scalars(entry.getValue()));
        }
        for (String key : collided) {
            byKey.remove(key);
            // 이름도 같이 빼야 한다 — names() 를 돌며 값을 옮겨 담는 쪽이 null 을 "빈 목록"으로 다시 읽어 fail-closed 가 풀린다.
            names.remove(firstNameOf.get(key));
        }
        return byKey.isEmpty() ? EMPTY : new RequestAttributes(Map.copyOf(byKey), Set.copyOf(names));
    }

    private static List<String> scalars(Object value) {
        List<String> out = new ArrayList<>();
        if (value == null) {
            return out;
        }
        if (value instanceof Collection<?> collection) {
            for (Object element : collection) {
                if (element != null) {
                    out.add(element.toString());
                }
            }
            return out;
        }
        if (value instanceof Object[] array) {
            for (Object element : array) {
                if (element != null) {
                    out.add(element.toString());
                }
            }
            return out;
        }
        out.add(value.toString());
        return out;
    }

    /** 구분자를 떼고 소문자로 — 표기 차이만 흡수한다. */
    public static String normalize(String name) {
        if (name == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                out.append(Character.toLowerCase(c));
            }
        }
        return out.toString();
    }

    public boolean isEmpty() {
        return values.isEmpty();
    }

    /** 이 이름의 값이 실려 왔는가. 빈 목록으로 실려 온 것도 {@code true} 다. */
    public boolean has(String name) {
        return values.containsKey(normalize(name));
    }

    /** 이 이름의 값 목록. 안 실려 왔으면 {@code null} — 빈 목록({@code []})과 구분된다. */
    public List<String> values(String name) {
        return values.get(normalize(name));
    }

    /**
     * 이 이름의 값을 더한 묶음 — 이미 같은 이름(표기 차이 포함)이 실려 왔으면 실린 값이 이기고 이 묶음 그대로다.
     */
    public RequestAttributes with(String name, List<String> added) {
        if (has(name)) {
            return this;
        }
        Map<String, Object> raw = new LinkedHashMap<>();
        for (String carried : names) {
            raw.put(carried, values(carried));
        }
        raw.put(name, added);
        return of(raw);
    }

    /** 실려 온 이름들(원래 표기). 로그·화면용이고 값은 담지 않는다. */
    public Set<String> names() {
        return names;
    }

    /**
     * 정규화한 이름과 값으로만 정해지는 SHA-256 hex — 같은 묶음이면 이름의 표기·실린 순서와 무관하게 같고, 값을 드러내지 않는다. 한 이름의 값
     * 순서는 그대로 센다(다르게 세면 다른 묶음으로 읽혀 좁아지는 쪽이다).
     */
    public String fingerprint() {
        StringBuilder canonical = new StringBuilder();
        // 길이를 앞에 붙여 구분자를 품은 값이 다른 묶음과 같은 글자열로 접히지 않게 한다.
        new TreeMap<>(values).forEach((key, list) -> {
            canonical.append(key.length()).append(':').append(key).append(list.size()).append(';');
            list.forEach(v -> canonical.append(v.length()).append(':').append(v));
        });
        return Hashes.sha256Hex(canonical.toString());
    }
}
