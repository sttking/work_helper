package com.daquv.quviagent.relay;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 사람이 확인 카드의 비밀 칸에 쳐 넣은 값 — 결정 요청에서 대기 중인 도구 스레드로 메모리로만 건너간다.
 *
 * <p>계약: 로그·감사·스트림·DB 에 쓰지 않는다. {@link #toString} 은 값을 가린다. 한 번 {@link #take} 한 뒤에는 비운다.
 */
public final class CardSecrets {

    public static final CardSecrets NONE = new CardSecrets(Map.of());


    /** 값 하나의 길이 상한 — 카드의 비밀 칸이 받는 만큼이다. */
    public static final int MAX_LENGTH = 8192;

    private final Map<String, String> values;
    private final Map<String, String> issued = new LinkedHashMap<>();

    public CardSecrets(Map<String, String> values) {
        this.values = values == null ? new LinkedHashMap<>() : new LinkedHashMap<>(values);
    }

    public Set<String> names() {
        return values.keySet();
    }

    public boolean isEmpty() {
        return values.isEmpty();
    }

    public boolean has(String name) {
        String v = values.get(name);
        return v != null && !v.isEmpty();
    }

    /** 이름의 값. 없으면 null — 쓰는 쪽이 "이 칸이 비었다" 로 거절한다. */
    public String get(String name) {
        return values.get(name);
    }

    /** 사람이 치지 않은 비밀 칸의 값 — 승인된 뒤, 쓰기 직전에 넣는다. */
    public void put(String name, String value) {
        if (this == NONE) {
            throw new IllegalStateException("NONE is shared; a write that takes a value is handed its own");
        }
        values.put(name, value);
    }

    /**
     * 쓰기가 낸 값(발급한 비밀번호·코드)을 사람에게만 건넬 자리에 둔다 — 도구 결과·기록·감사에는 가지 않는다.
     */
    public void issue(String name, String value) {
        if (this == NONE) {
            throw new IllegalStateException("NONE is shared; a write that issues a value is handed its own");
        }
        issued.put(name, value);
    }

    public Map<String, String> issued() {
        return new LinkedHashMap<>(issued);
    }

    /** 쓰고 나면 들고 있지 않는다. */
    public void clear() {
        values.clear();
        issued.clear();
    }

    @Override
    public String toString() {
        return "CardSecrets" + values.keySet() + "+issued" + issued.keySet();
    }
}
