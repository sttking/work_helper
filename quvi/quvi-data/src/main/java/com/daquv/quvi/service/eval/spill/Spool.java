package com.daquv.quvi.service.eval.spill;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * 뒤에 붙이기만 하는 목록 — 채점 범위({@link SpillScope})의 힙 예산 안에서는 힙에 두고, 예산을 넘는 순간
 * 그때까지의 원소를 파일로 옮긴 뒤 이어 붙인다.
 *
 * <p>계약: 순서대로 읽는 것이 싸다. 파일로 간 뒤의 {@link #get} 은 앞으로 가면 이어 읽고 뒤로 가면 처음부터
 * 다시 읽는다. 한 채점 스레드 안에서만 쓴다.
 */
final class Spool<T> extends AbstractList<T> {

    private static final int IO_BUFFER = 64 * 1024;

    private final SpillScope scope;
    private final SpoolCodec<T> codec;
    // 남이 가진 힙 목록을 감싼 것 — 예산에 세지 않고 붙이지도 않는다.
    private final boolean adopted;

    private List<T> heap;
    private long heapCells;
    private SpillScope.SpillFile file;
    private DataOutputStream out;
    private int size;

    private DataInputStream cursor;
    private int cursorNext;
    private T last;
    private int lastIndex = -1;
    private boolean closed;
    private boolean sealed;

    private Spool(SpillScope scope, SpoolCodec<T> codec, List<T> heap, long heapCells, boolean adopted) {
        this.scope = scope;
        this.codec = codec;
        this.adopted = adopted;
        this.heap = heap;
        this.heapCells = heapCells;
        this.size = heap.size();
    }

    /** 힙에서 시작해 예산을 넘으면 파일로 간다. */
    static <T> Spool<T> inMemory(SpillScope scope, SpoolCodec<T> codec) {
        return new Spool<>(scope, codec, new ArrayList<>(), 0, false);
    }

    /** 처음부터 파일에 쓴다 — 힙 예산을 잡지 않는다. */
    static <T> Spool<T> onDisk(SpillScope scope, SpoolCodec<T> codec) {
        Spool<T> spool = inMemory(scope, codec);
        spool.spill();
        return spool;
    }

    /** 이미 예산을 잡아 둔 힙 목록을 그대로 넘겨받는다 — 정렬이 끝난 run 처럼 다시 셀 필요가 없을 때. */
    static <T> Spool<T> reserved(SpillScope scope, SpoolCodec<T> codec, List<T> reserved, long reservedCells) {
        return new Spool<>(scope, codec, reserved, reservedCells, false);
    }

    static <T> Spool<T> adopt(SpillScope scope, SpoolCodec<T> codec, List<T> foreign) {
        return new Spool<>(scope, codec, foreign, 0, true);
    }

    SpillScope scope() {
        return scope;
    }

    boolean onDisk() {
        return heap == null;
    }

    @Override
    public boolean add(T item) {
        if (adopted) {
            throw new UnsupportedOperationException("남의 목록을 감싼 spool 에는 붙이지 않는다");
        }
        ensureOpen();
        if (sealed) {
            throw new IllegalStateException("쓰기를 끝낸 spool 에는 붙이지 않는다");
        }
        if (size == Integer.MAX_VALUE) {
            throw SpillException.limitReached("채점 비교의 한 결과가 " + Integer.MAX_VALUE + "행을 넘었습니다");
        }
        if (heap != null) {
            int cells = codec.cells(item);
            if (scope.reserve(cells)) {
                heap.add(item);
                heapCells += cells;
                size++;
                modCount++;
                return true;
            }
            spill();
        }
        write(item);
        size++;
        modCount++;
        return true;
    }

    @Override
    public int size() {
        return size;
    }

    @Override
    public T get(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("index " + index + ", size " + size);
        }
        ensureOpen();
        if (heap != null) {
            return heap.get(index);
        }
        if (index == lastIndex) {
            return last;
        }
        try {
            if (cursor == null || index < cursorNext) {
                closeCursor();
                cursor = openReader();
                cursorNext = 0;
            }
            while (cursorNext < index) {
                codec.read(cursor);
                cursorNext++;
            }
            last = codec.read(cursor);
            lastIndex = index;
            cursorNext++;
            return last;
        } catch (IOException e) {
            throw new SpillException("채점 비교의 임시 파일을 읽지 못했습니다: " + e.getMessage(), e);
        }
    }

    @Override
    public Iterator<T> iterator() {
        ensureOpen();
        if (heap != null) {
            return heap.subList(0, size).iterator();
        }
        return new FileIterator(size);
    }

    /** 쓰기를 끝낸다 — 파일 핸들과 쓰기 버퍼를 놓고, 읽기는 파일을 새로 연다. 그 뒤로는 붙이지 않는다. */
    void seal() {
        sealed = true;
        if (out == null) {
            return;
        }
        try {
            out.flush();
        } catch (IOException e) {
            throw new SpillException("채점 비교의 임시 파일을 쓰지 못했습니다: " + e.getMessage(), e);
        }
        closeQuietly(out);
        out = null;
    }

    /** 이 spool 을 버린다 — 힙 예산을 돌려주고 파일을 지운다. 다시 쓰지 않는다. */
    void discard() {
        if (closed || adopted) {
            return;
        }
        closed = true;
        scope.release(heapCells);
        heapCells = 0;
        heap = null;
        closeCursor();
        closeQuietly(out);
        out = null;
        if (file != null) {
            try {
                Files.deleteIfExists(file.path());
            } catch (IOException ignored) {
                // 범위를 닫을 때 디렉토리째 지운다.
            }
        }
    }

    private void spill() {
        try {
            file = scope.newFile();
            out = new DataOutputStream(new BufferedOutputStream(
                    new CountingOutputStream(scope.openWrite(file), scope), IO_BUFFER));
            scope.track(out);
            List<T> moved = heap;
            heap = null;
            for (T item : moved) {
                codec.write(out, item);
            }
            scope.release(heapCells);
            heapCells = 0;
        } catch (IOException e) {
            throw new SpillException("채점 비교의 임시 파일을 쓰지 못했습니다: " + e.getMessage(), e);
        }
    }

    private void write(T item) {
        try {
            codec.write(out, item);
        } catch (IOException e) {
            throw new SpillException("채점 비교의 임시 파일을 쓰지 못했습니다: " + e.getMessage(), e);
        }
    }

    private DataInputStream openReader() throws IOException {
        if (out != null) {
            out.flush();
        }
        DataInputStream in = new DataInputStream(new BufferedInputStream(scope.openRead(file), IO_BUFFER));
        scope.track(in);
        return in;
    }

    private void closeCursor() {
        closeQuietly(cursor);
        cursor = null;
        cursorNext = 0;
        lastIndex = -1;
        last = null;
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("버린 spool 이다");
        }
        scope.ensureOpen();
    }

    private void closeQuietly(Closeable c) {
        if (c == null) return;
        scope.untrack(c);
        try {
            c.close();
        } catch (IOException | RuntimeException ignored) {
            // 읽기·쓰기를 끝낸 자리다 — 닫기 실패가 결과를 바꾸지 않는다(상한을 넘긴 뒤의 flush 도 여기로 온다).
        }
    }

    private final class FileIterator implements Iterator<T>, AutoCloseable {
        private final int end;
        private DataInputStream in;
        private int next;

        FileIterator(int end) {
            this.end = end;
        }

        @Override
        public boolean hasNext() {
            if (next < end) {
                return true;
            }
            closeQuietly(in);
            in = null;
            return false;
        }

        @Override
        public void close() {
            closeQuietly(in);
            in = null;
            next = end;
        }

        @Override
        public T next() {
            if (next >= end) {
                throw new NoSuchElementException();
            }
            try {
                if (in == null) {
                    in = openReader();
                }
                T item = codec.read(in);
                next++;
                if (next >= end) {
                    closeQuietly(in);
                    in = null;
                }
                return item;
            } catch (EOFException e) {
                throw new SpillException("채점 비교의 임시 파일이 중간에 끊겼습니다", e);
            } catch (IOException e) {
                throw new SpillException("채점 비교의 임시 파일을 읽지 못했습니다: " + e.getMessage(), e);
            }
        }
    }

    /** 쓴 byte 를 범위에 알린다 — 디스크 상한을 쓰는 자리에서 잰다. */
    private static final class CountingOutputStream extends FilterOutputStream {
        private final SpillScope scope;

        CountingOutputStream(OutputStream out, SpillScope scope) {
            super(out);
            this.scope = scope;
        }

        @Override
        public void write(int b) throws IOException {
            scope.onBytes(1);
            out.write(b);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            scope.onBytes(len);
            out.write(b, off, len);
        }
    }
}
