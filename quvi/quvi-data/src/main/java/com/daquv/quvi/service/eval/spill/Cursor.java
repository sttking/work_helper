package com.daquv.quvi.service.eval.spill;

import java.util.Iterator;
import java.util.List;

/**
 * 목록을 앞에서부터 한 번 읽는다 — 디스크로 간 spool 이면 파일 핸들을 쥐므로 다 읽지 않고 멈출 때 닫는다.
 * 힙 목록이면 닫기는 아무것도 하지 않는다.
 */
public final class Cursor<T> implements Iterator<T>, AutoCloseable {

    private final Iterator<T> it;

    private Cursor(Iterator<T> it) {
        this.it = it;
    }

    public static <T> Cursor<T> of(List<T> list) {
        return new Cursor<>(list.iterator());
    }

    @Override
    public boolean hasNext() {
        return it.hasNext();
    }

    @Override
    public T next() {
        return it.next();
    }

    @Override
    public void close() {
        if (it instanceof AutoCloseable c) {
            try {
                c.close();
            } catch (Exception ignored) {
                // 읽기를 그만둔 자리다 — 닫기 실패가 결과를 바꾸지 않는다.
            }
        }
    }
}
