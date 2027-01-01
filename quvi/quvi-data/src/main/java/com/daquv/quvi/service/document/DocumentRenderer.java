package com.daquv.quvi.service.document;

import java.util.List;
import java.util.Locale;

/**
 * 행 하나를 문서 하나로 쓴다 — 맥락 컬럼을 {@code name: value} 머리로 두고 빈 줄 뒤에 본문을 둔다.
 */
public final class DocumentRenderer {

    private DocumentRenderer() {
    }

    /** 한 Document Key 가 행 둘 이상으로 나왔다 — 어느 행이 그 문서인지 정할 수 없어 읽지 않는다. */
    public static class DuplicateKeyException extends DocumentReadFailure {

        public DuplicateKeyException() {
            super(Kind.DUPLICATE_KEY, "같은 Document Key 의 행이 둘 이상입니다 — Document 는 행 하나이고 Document Key 는 결과에서 유일해야 합니다."
                    + " 이 Document 는 읽지 않았습니다. 문장이 키마다 한 행을 내게 고치십시오.");
        }
    }

    /**
     * @param columns 결과 헤더 이름 — 계약 컬럼은 대소문자 무관으로 알아본다
     * @throws DuplicateKeyException 행이 둘 이상일 때
     */
    public static String render(List<String> columns, List<Object[]> rows) throws DuplicateKeyException {
        if (rows.size() > 1) {
            throw new DuplicateKeyException();
        }
        if (rows.isEmpty()) {
            return "";
        }
        Object[] row = rows.get(0);
        int body = indexOf(columns, DocumentQueryContract.BODY);
        StringBuilder head = new StringBuilder();
        for (int i = 0; i < columns.size(); i++) {
            if (i == body || isContractColumn(columns.get(i))) {
                continue;
            }
            head.append(columns.get(i)).append(": ").append(text(cell(row, i))).append('\n');
        }
        String text = head.length() > 0 ? head + "\n" + text(cell(row, body)) : text(cell(row, body));
        return text.trim();
    }

    /** 본문 컬럼의 글만 — 맥락 컬럼 머리 없이. 행이 없으면 빈 문자열. */
    public static String bodyOf(List<String> columns, List<Object[]> rows) {
        return rows.isEmpty() ? "" : text(cell(rows.get(0), indexOf(columns, DocumentQueryContract.BODY)));
    }

    private static boolean isContractColumn(String column) {
        String name = column == null ? "" : column.trim().toLowerCase(Locale.ROOT);
        return DocumentQueryContract.isKeyColumn(name) || name.equals(DocumentQueryContract.UPDATED_AT);
    }

    static int indexOf(List<String> columns, String name) {
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i) != null && columns.get(i).trim().equalsIgnoreCase(name)) {
                return i;
            }
        }
        return -1;
    }

    private static Object cell(Object[] row, int index) {
        return index < 0 || row == null || index >= row.length ? null : row[index];
    }

    /** null 은 빈 문자열이다 — 행은 있고 칸이 비어 있는 것은 부재가 아니다. */
    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }
}
