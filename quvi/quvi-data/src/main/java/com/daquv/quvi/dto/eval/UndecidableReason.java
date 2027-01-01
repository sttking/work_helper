package com.daquv.quvi.dto.eval;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Undecidable의 사유 하나 — 종류와 산문. 종류가 곧 사람이 할 일을 가른다.
 *
 * <p>영속·wire 형태는 {@code "[종류] 산문 / [종류] 산문"} 한 줄이다({@link #join}·{@link #parse}). 종류가
 * 없는 옛 행은 산문만 남고 종류는 null 이다 — 지금은 없는 종류를 단 옛 행(예: {@code [ERROR]})도 같다.
 */
public record UndecidableReason(Kind kind, String text) {

    public enum Kind {
        /** SQL 을 roll-up 가능한 모양으로 읽지 못함 — 그쪽 SQL 을 판정 가능한 모양으로 다시 쓸 일. */
        SHAPE,
        /** 굵은 쪽 측정값을 세밀한 쪽에서 되살릴 재료가 없거나 집계 형태가 화이트리스트 밖 — 양쪽 투영을 볼 일. */
        MEASURE,
        /** FROM·JOIN·WHERE 가 구조로 다름 — 기반 행 집합이 같지 않아 roll-up 을 믿을 수 없다. pred 를 볼 일. */
        BASE_ROWSET,
        /** 묶음 키가 포함 관계가 아님 — 어느 쪽을 roll-up 할지 정해지지 않는다. pred 를 볼 일. */
        KEYS,
        /** 가산성 미선언 — Semantic Layer 에 가산성을 저작할 일. */
        ADDITIVITY,
        /**
         * 선언된 가산성이 roll-up 을 막음(비가산 값, 또는 반가산 값을 시간 축을 빼고 roll-up) — 저작은 끝났다.
         * 묶음 단위 차이가 질문에 맞는지 사람이 볼 일: pred 결함이거나, 정의 선택이면 대체 gold.
         */
        NON_SUMMABLE
    }

    private static final String SEPARATOR = " / ";
    private static final Pattern TAGGED = Pattern.compile("^\\[([A-Z_]+)]\\s*(.*)$", Pattern.DOTALL);
    // 다음 사유의 시작 = 구분자 뒤에 태그가 오는 자리. 산문 안의 " / " 는 태그가 따라오지 않아 갈리지 않는다.
    private static final Pattern NEXT = Pattern.compile("\\s/\\s(?=\\[[A-Z_]+]\\s)");

    public String render() {
        return "[" + kind + "] " + text;
    }

    public static String join(List<UndecidableReason> reasons) {
        StringBuilder sb = new StringBuilder();
        for (UndecidableReason r : reasons) {
            if (sb.length() > 0) sb.append(SEPARATOR);
            sb.append(r.render());
        }
        return sb.toString();
    }

    public static List<UndecidableReason> parse(String detail) {
        List<UndecidableReason> out = new ArrayList<>();
        if (detail == null || detail.isBlank()) return out;
        for (String part : NEXT.split(detail)) {
            Matcher m = TAGGED.matcher(part.strip());
            if (m.matches()) {
                out.add(new UndecidableReason(kindOf(m.group(1)), m.group(2)));
            } else {
                out.add(new UndecidableReason(null, part.strip()));
            }
        }
        return out;
    }

    /** 종류만, 등장 순서대로 중복 없이. 종류가 없는 옛 행은 비어 있다. */
    public static List<Kind> kindsOf(String detail) {
        Set<Kind> kinds = new LinkedHashSet<>();
        for (UndecidableReason r : parse(detail)) {
            if (r.kind() != null) kinds.add(r.kind());
        }
        return new ArrayList<>(kinds);
    }

    private static Kind kindOf(String raw) {
        try {
            return Kind.valueOf(raw.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
