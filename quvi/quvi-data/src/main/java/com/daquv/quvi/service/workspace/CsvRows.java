package com.daquv.quvi.service.workspace;

import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.List;

/**
 * 최소 RFC 4180 CSV 리더 — 인용, 인용 안의 개행, {@code ""} 이스케이프만 안다. 구분자는 쉼표(탭을 줄 수 있다).
 *
 * <p>레코드를 하나씩 돌려준다 — 호출자가 agent 의 글자 예산에 싣는 동안 전체 행 목록을 만들지 않는다. 줄 단위로
 * 나누지 않는 것은 인용 안의 개행·쉼표 때문이다. 타입 추론은 하지 않고 문자열 격자만 낸다.
 */
public final class CsvRows implements AutoCloseable {

    private final Reader reader;
    private final char delimiter;
    private int pushback = -2;

    public CsvRows(Reader reader) {
        this(reader, ',');
    }

    public CsvRows(Reader reader, char delimiter) {
        this.reader = reader;
        this.delimiter = delimiter;
    }

    /** 다음 레코드. 파일 끝이면 null. 빈 줄도 한 칸짜리 레코드로 돌려준다(호출자가 판단). */
    public List<String> next() throws IOException {
        int c = read();
        if (c < 0) {
            return null;
        }
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        while (true) {
            if (c < 0) {
                row.add(field.toString());
                return row;
            }
            if (quoted) {
                if (c == '"') {
                    int n = read();
                    if (n == '"') {
                        field.append('"');
                    } else {
                        quoted = false;
                        c = n;
                        continue;
                    }
                } else {
                    field.append((char) c);
                }
            } else if (c == '"' && field.length() == 0) {
                quoted = true;
            } else if (c == delimiter) {
                row.add(field.toString());
                field.setLength(0);
            } else if (c == '\n') {
                row.add(field.toString());
                return row;
            } else if (c == '\r') {
                int n = read();
                if (n != '\n' && n >= 0) {
                    pushback = n;
                }
                row.add(field.toString());
                return row;
            } else {
                field.append((char) c);
            }
            c = read();
        }
    }

    private int read() throws IOException {
        if (pushback != -2) {
            int v = pushback;
            pushback = -2;
            return v;
        }
        return reader.read();
    }

    @Override
    public void close() throws IOException {
        reader.close();
    }
}
