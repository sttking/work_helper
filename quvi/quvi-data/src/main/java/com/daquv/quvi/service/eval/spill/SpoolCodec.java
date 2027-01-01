package com.daquv.quvi.service.eval.spill;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;

/** spool 원소 하나의 디스크 표현. {@link #cells} 는 힙 예산을 셀 때 쓰는 그 원소의 칸 수다. */
interface SpoolCodec<T> {

    void write(DataOutput out, T item) throws IOException;

    T read(DataInput in) throws IOException;

    int cells(T item);

    /** 결과 행 — 칸 수는 행마다 다를 수 있다(null 행도 그대로 되읽힌다). */
    SpoolCodec<Object[]> ROWS = new SpoolCodec<>() {
        @Override
        public void write(DataOutput out, Object[] row) throws IOException {
            if (row == null) {
                out.writeInt(-1);
                return;
            }
            out.writeInt(row.length);
            for (Object v : row) CellCodec.write(out, v);
        }

        @Override
        public Object[] read(DataInput in) throws IOException {
            int n = in.readInt();
            if (n < 0) return null;
            Object[] row = new Object[n];
            for (int i = 0; i < n; i++) row[i] = CellCodec.read(in);
            return row;
        }

        @Override
        public int cells(Object[] row) {
            return row == null ? 1 : Math.max(1, row.length);
        }
    };

    /** 값 하나 — 컬럼 vector 의 칸. */
    SpoolCodec<Object> VALUES = new SpoolCodec<>() {
        @Override
        public void write(DataOutput out, Object v) throws IOException {
            CellCodec.write(out, v);
        }

        @Override
        public Object read(DataInput in) throws IOException {
            return CellCodec.read(in);
        }

        @Override
        public int cells(Object v) {
            return 1;
        }
    };
}
