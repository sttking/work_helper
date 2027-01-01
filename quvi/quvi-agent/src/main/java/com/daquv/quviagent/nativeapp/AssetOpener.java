package com.daquv.quviagent.nativeapp;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;

/** 릴리스 파일의 바이트를 연다. */
interface AssetOpener {

    /**
     * @param handle {@link Release.ReleaseFile#handle()}
     * @param range  받은 {@code Range} 헤더 그대로(없으면 null) — 이어받기가 206 을 받는다. 못 받는 출처는 전체를 200 으로 준다
     * @throws IOException 출처에 닿지 못했거나 그 파일이 없다
     */
    Opened open(String handle, String range) throws IOException;

    /** 한 파일의 구간을 잇달아 여는 쪽이 쓴다 — 출처를 찾는 일이 드는 곳은 그 일을 한 번만 한다. 한 스레드에서만 쓴다. */
    default PartOpener parts(String handle) {
        return range -> open(handle, range);
    }

    /** 한 handle 의 바이트가 바뀌지 않는다 — 읽은 작은 파일을 다시 받지 않아도 된다. */
    default boolean immutable() {
        return false;
    }

    /** 정해진 파일 하나를 연다 — {@code range} 는 {@link #open} 과 같다. */
    interface PartOpener {
        Opened open(String range) throws IOException;
    }

    /**
     * 열린 파일 — {@code headers} 는 소문자 이름이고 content-length·content-range·accept-ranges·etag·last-modified 만 싣는다.
     * 본문은 열린 자원을 쥐므로 받은 쪽이 닫는다.
     */
    record Opened(int status, Map<String, String> headers, InputStream body) implements AutoCloseable {

        @Override
        public void close() throws IOException {
            body.close();
        }
    }
}
