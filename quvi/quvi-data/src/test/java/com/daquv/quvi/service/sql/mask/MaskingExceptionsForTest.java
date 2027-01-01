package com.daquv.quvi.service.sql.mask;

/** Masking Exception 의 정적 연결을 테스트 하나 동안 바꾼다 — 바꾸는 테스트는 {@code @Isolated} 여야 한다. */
public final class MaskingExceptionsForTest {

    private MaskingExceptionsForTest() {
    }

    public static AutoCloseable use(MaskingViewer.ExceptionLookup lookup) {
        MaskingViewer.ExceptionLookup previous = MaskingViewer.exceptions();
        MaskingViewer.useExceptions(lookup);
        return () -> MaskingViewer.useExceptions(previous);
    }
}
