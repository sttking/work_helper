package com.daquv.quvi.service.document;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Document Query 의 출력 계약 — 결과 컬럼 이름에서 Document Key·본문·갱신시각·맥락 컬럼을 가른다.
 *
 * <p>이름은 대소문자를 가리지 않는다 — 인용하지 않은 별칭을 Oracle 은 대문자로, PostgreSQL 은 소문자로
 * 접는다. 판정 결과의 키 이름은 소문자 정규형이라 저장 스냅숏이 방언에 따라 갈리지 않는다.
 *
 * @param keyColumns     순서가 값의 일부다 — {@code doc_key} 하나 또는 {@code doc_key_1..N}
 * @param contextColumns 결과에 나온 순서 그대로의 원래 이름
 */
public record DocumentQueryContract(List<String> keyColumns, boolean hasUpdatedAt, List<String> contextColumns) {

    public static final String KEY = "doc_key";
    public static final String BODY = "body";
    public static final String UPDATED_AT = "updated_at";

    /** 좌표 폭(1024자)이 키 값 × 이 수를 덮는다. */
    public static final int MAX_KEY_PARTS = 8;

    private static final Pattern NUMBERED_KEY = Pattern.compile("doc_key_(\\d+)");

    public DocumentQueryContract {
        keyColumns = List.copyOf(keyColumns);
        contextColumns = List.copyOf(contextColumns);
    }

    /** @param name 소문자로 접은 컬럼 이름 */
    static boolean isKeyColumn(String name) {
        return name.equals(KEY) || NUMBERED_KEY.matcher(name).matches();
    }

    /**
     * @throws IllegalArgumentException 계약을 못 채웠을 때 — 메시지가 그대로 등록 화면에 뜬다
     */
    public static DocumentQueryContract of(List<String> resultColumns) {
        boolean plainKey = false;
        boolean body = false;
        boolean updatedAt = false;
        List<Integer> numbers = new ArrayList<>();
        List<String> context = new ArrayList<>();
        List<String> seen = new ArrayList<>();

        for (String raw : resultColumns) {
            String name = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
            if (seen.contains(name)) {
                throw new IllegalArgumentException("결과에 같은 이름의 컬럼이 둘 있습니다: " + raw);
            }
            seen.add(name);
            Matcher numbered = NUMBERED_KEY.matcher(name);
            if (name.equals(KEY)) {
                plainKey = true;
            } else if (numbered.matches()) {
                numbers.add(Integer.parseInt(numbered.group(1)));
            } else if (name.equals(BODY)) {
                body = true;
            } else if (name.equals(UPDATED_AT)) {
                updatedAt = true;
            } else {
                context.add(raw);
            }
        }

        if (plainKey && !numbers.isEmpty()) {
            throw new IllegalArgumentException(
                    "Document Key 는 doc_key 하나이거나 doc_key_1, doc_key_2, … 여야 합니다 — 둘을 섞을 수 없습니다.");
        }
        List<String> keys = new ArrayList<>();
        if (plainKey) {
            keys.add(KEY);
        } else {
            numbers.sort(Integer::compareTo);
            for (int i = 0; i < numbers.size(); i++) {
                if (numbers.get(i) != i + 1) {
                    throw new IllegalArgumentException(
                            "Document Key 번호는 1부터 빠짐없이 이어져야 합니다: doc_key_" + numbers);
                }
                keys.add(KEY + "_" + (i + 1));
            }
        }
        if (keys.isEmpty()) {
            throw new IllegalArgumentException(
                    "결과에 Document Key 가 없습니다 — Document 하나를 지목하는 컬럼을 doc_key 로 내십시오.");
        }
        if (keys.size() > MAX_KEY_PARTS) {
            throw new IllegalArgumentException("Document Key 는 컬럼 " + MAX_KEY_PARTS + "개까지입니다.");
        }
        if (!body) {
            throw new IllegalArgumentException(
                    "결과에 body 가 없습니다 — Document 본문이 될 컬럼을 body 로 내십시오.");
        }
        return new DocumentQueryContract(keys, updatedAt, context);
    }
}
