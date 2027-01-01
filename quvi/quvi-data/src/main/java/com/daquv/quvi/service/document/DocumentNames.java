package com.daquv.quvi.service.document;

import java.util.StringJoiner;

import com.daquv.quvi.entity.Document;
import com.daquv.quvi.util.Hashes;

/**
 * 색인 전 문서의 이름 — Document Key 에서 유도하고, Universe 안에서 <b>유일해야 한다</b>. LLM 이 쓴 이름이 들어오면 그것으로 바뀐다.
 *
 * <p><b>계약 — 같은 문서면 같은 이름이고, 다른 문서면 다른 이름이다.</b> 이름이 겹치면 이름 유일 제약에
 * 걸려 그 문서가 서지 못한다. 그래서 길이 상한을 넘으면 뒤를 자르지 않고 <b>키 전체의 지문</b>으로
 * 갈아 끼운다.
 *
 * <p>이름은 문서가 선 시점의 문장 이름으로 만들고 그 뒤 따라가지 않는다 — identity 는 이름이 아니라 좌표다.
 */
public final class DocumentNames {

    private static final String KEY_MARK = "#";
    private static final String DIGEST_MARK = "~";
    private static final int DIGEST_HEX = 12;

    private DocumentNames() {
    }

    public static String of(String queryName, DocumentKey key) {
        StringJoiner values = new StringJoiner("|");
        for (Object part : key.key()) {
            values.add(citable(String.valueOf(part)));
        }
        String plain = citable(queryName) + KEY_MARK + values;
        if (plain.length() <= Document.MAX_NAME) {
            return plain;
        }
        return digested(queryName, key);
    }

    /** 지문 꼴 이름 — 같은 이름을 다른 좌표가 이미 쥐고 있을 때 쓴다. */
    public static String digested(String queryName, DocumentKey key) {
        String digest = DIGEST_MARK + Hashes.sha256Hex(key.identityKey()).substring(0, DIGEST_HEX);
        int room = Document.MAX_NAME - (KEY_MARK.length() + digest.length());
        String name = citable(queryName);
        String head = name.length() <= room ? name : name.substring(0, Math.max(0, room));
        return head + KEY_MARK + digest;
    }

    /**
     * 인용 {@code [[이름]]} 의 과녁이 될 수 있는 꼴 — 인용 괄호와 제어 문자는 공백이 되고 공백은 하나로 줄어든다.
     * 괄호나 줄바꿈이 남은 이름은 어떤 인용으로도 가리킬 수 없다. 비면 빈 문자열이고, 길이는 줄기만 한다.
     */
    public static String citable(String raw) {
        return raw.replaceAll("[\\p{Cntrl}\\[\\]]", " ").replaceAll("\\s+", " ").trim();
    }

    /**
     * 인용으로 읽히지 않는 글 — 겹친 괄호를 홑괄호로 줄여 {@code [[이름]]} 이 {@code [이름]} 이 된다. 생성된 설명은
     * 인용을 싣지 않는다: 쓴 항목의 rename 은 그 설명을 고쳐 쓰지 않고 검사도 보지 않아 아무도 책임지지 않는 인용이 된다.
     * 길이는 줄기만 한다.
     */
    public static String uncited(String text) {
        return text.replaceAll("\\[{2,}", "[").replaceAll("]{2,}", "]");
    }

    /** 같은 이름을 쓰는 다른 문서와 구별하는 짧은 지문 — 이 문서의 Document Key 에서 유도한다. */
    public static String fingerprint(String sourceRef) {
        return Hashes.sha256Hex(DocumentKey.parse(sourceRef).identityKey()).substring(0, 6);
    }
}
