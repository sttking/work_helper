package com.daquv.quviagent.sandbox;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 대화의 docker 볼륨 안의 파일을 넣고 꺼내는 곳 — 경로가 아니라 바이트 스트림이다. 볼륨은 데몬이 있는 박스의 것이라 이 JVM 이 그
 * 디렉토리를 열 수 없다. 이름은 작업 공간 기준 상대 경로('/' 구분)다.
 */
interface VolumeFiles {

    /** 올릴 파일 하나 — {@code file} 은 이 JVM 의 작업 공간 안의 파일이다. */
    record Upload(String name, Path file, long size, long modifiedMillis) {
    }

    /** 꺼낸 파일의 내용을 받는 쪽. 한 번 불리면 {@code content} 를 끝까지 읽거나 던져야 한다. */
    interface FileSink {
        void file(String name, long size, InputStream content) throws IOException;
    }

    /**
     * 볼륨에서 읽은 목록.
     *
     * @param files  이름 → 크기와 수정 시각으로 만든 표지. 같은 표지는 같은 파일이다
     * @param unread 컨테이너 사용자가 읽지 못하는 폴더와 {@code outputs/} 의 파일 — 그 안은 목록에 없다
     * @param misnamed 이름을 글자로 읽지 못하거나 제어 문자가 든 파일 — 읽지 못한 자리를 {@code \xNN} 으로 적은 이름 → 표지. 보이는 데만
     *                 쓴다: 이 이름으로는 꺼내지 못한다
     * @param whole  {@code unread} 밖은 빠짐없이 보았다
     */
    record Listing(Map<String, String> files, Set<String> unread, Map<String, String> misnamed, boolean whole) {

        /** 이 이름이 목록에 없으면 볼륨에도 없는가. */
        boolean covers(String name) {
            return whole && unread.stream().noneMatch(u -> name.equals(u) || name.startsWith(u + "/"));
        }
    }

    /**
     * 올린 원본과 {@code outputs/} 의 일반 파일 — 홈과 로그인 디렉토리는 없다({@link #listLogin}). 읽지 못하는 폴더는 건너뛰고
     * {@link Listing#unread} 에 적는다. 컨테이너가 돌고 있어야 한다.
     */
    Listing list(String container) throws IOException;

    /** 오케스트레이터의 로그인 디렉토리({@code .orchestrator/<leaf>/}) 안의 일반 파일. 디렉토리가 없으면 빈 목록이다. 컨테이너가 돌고 있어야 한다. */
    Listing listLogin(String container, String leaf) throws IOException;

    /**
     * 볼륨을 쓸 수 있게 갖추고(뿌리와 {@code outputs/} 가 컨테이너 사용자의 것) 파일을 올리고 지울 것을 지운 뒤의 파일 목록
     * ({@link Listing#files})을 돌려준다. 컨테이너 없이 된다 — 컨테이너를 만들기 전에 불린다.
     */
    Map<String, String> put(String volume, String user, List<Upload> uploads, List<String> removed) throws IOException;

    /** {@code names} 의 파일을 꺼낸다. 없어진 것은 건너뛴다. 컨테이너가 돌고 있어야 한다. */
    void take(String container, Collection<String> names, FileSink sink) throws IOException;

    /** {@link Listing#files} 의 표지에서 크기. */
    static long sizeOf(String token) {
        int bar = token.indexOf('|');
        return Long.parseLong(bar < 0 ? token : token.substring(0, bar));
    }
}
