package com.daquv.quviagent.workspace;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.daquv.quviagent.workspace.shell.ShellFs;

/**
 * 한 session 의 파일 작업 공간 — 올린 파일과 agent 가 만든 파일이 같이 산다. 쓰기는 {@value #OUTPUT_DIR}/ 아래뿐이고
 * 올린 파일은 agent 가 바꾸지 못한다. 구현은 링크를 따라가지 않고 session 디렉토리 밖을 열지 않는다.
 *
 * <p>모든 호출은 {@code (userId, sessionId)} 로 작업 공간을 가른다. 비활성이면 읽기는 빈 값을, 쓰기는
 * {@link IllegalStateException} 을 낸다.
 */
public interface Workspace {

    /** agent 가 만든 파일의 폴더. */
    String OUTPUT_DIR = "outputs";

    /**
     * agent 가 대화를 관리하려고 스스로 쓰는 파일(할 일 목록, 진행 메모)의 폴더 — {@value #OUTPUT_DIR}/ 안에 있다. 거기 있어야 어느 샌드박스
     * 단계에서든 쓸 수 있고 결과 파일만큼 오래 남는다. 답에 붙지 않는다({@link #isResult}).
     */
    String NOTES_DIR = "working-notes";

    /** 도구가 준 결과를 둔 폴더 — 사람이 올린 것도 답에 붙을 것도 아니다. agent 는 읽기만 한다. */
    String RESULT_DIR = "tool-results";

    /** 목록 항목. {@code name} 은 session 디렉토리 기준 상대 경로('/' 구분, NFC). */
    record Entry(String name, long sizeBytes, WorkspaceFileKinds.Kind kind, Instant modifiedAt) {}

    boolean isActive();

    /**
     * 이 session 의 디렉토리 — 없으면 만든다. 컨테이너 단계의 실행기는 이 디렉토리를 마운트하지 않고 안의 파일을 볼륨으로 스트림으로
     * 옮긴다. 비활성이면 {@link IllegalStateException}.
     */
    Path directory(String userId, String sessionId) throws IOException;

    /** 모든 session 디렉토리가 사는 곳. 비활성이면 null. */
    Path root();

    /** 해석기({@code Shell})가 보는 이 session 의 작업 공간 — 디렉토리가 없으면 만든다. 읽기는 session 전부, 쓰기는 {@value #OUTPUT_DIR}/ 아래뿐이다. */
    ShellFs open(String userId, String sessionId) throws IOException;

    /**
     * 올린 파일을 둔다. 이름은 정리하고(경로·제어 문자 제거, NFC) 같은 이름이 있으면 {@code name (2).ext} 로 비켜 둔다.
     * zip 은 풀어 안의 파일도 돌려준다 — 항목 수·전체 크기·항목당 크기에 상한이 있고 zip 안의 zip 은 풀지 않는다.
     *
     * @throws IllegalArgumentException 상한 초과, 쓸 수 없는 이름, 열리지 않는 zip
     */
    List<Entry> put(String userId, String sessionId, String filename, byte[] bytes) throws IOException;

    /** {@link #put(String, String, String, byte[])} 인데 내용이 디스크에 받아 둔 것일 수 있다 — 그때 상한은 {@link #maxFileBytes(String)} 다. */
    List<Entry> put(String userId, String sessionId, String filename, FileBody body) throws IOException;

    /** {@link #put} 인데 같은 이름·같은 내용이 이미 있으면 두지 않고 빈 목록을 돌려준다. */
    List<Entry> putIfNew(String userId, String sessionId, String filename, byte[] bytes) throws IOException;

    /**
     * agent 가 만든 파일을 {@value #OUTPUT_DIR}/ 아래에 쓴다. 같은 이름이면 덮어쓴다.
     *
     * @return 이름이 {@code outputs/...} 인 항목
     * @throws IllegalArgumentException 상한 초과, {@code ..} 가 든 이름
     */
    Entry write(String userId, String sessionId, String filename, byte[] bytes) throws IOException;

    /** {@link #write(String, String, String, byte[])} 인데 내용이 디스크에 받아 둔 것일 수 있다 — 그때 상한은 {@link #maxFileBytes(String)} 다. */
    Entry write(String userId, String sessionId, String filename, FileBody body) throws IOException;

    /**
     * 흘러드는 내용을 어느 대화의 것도 아닌 자리에 받는다. 받은 파일은 부른 쪽이 지운다.
     *
     * @param max 넘으면 거기서 멈춘다 — 그때 받은 파일은 {@code max} 보다 크다. 0 이하면 끝까지 받는다
     */
    Path receive(InputStream in, long max) throws IOException;

    /** 이 대화의 턴이 시작했다 — 이 턴이 고치는 파일은 지금의 내용이 앞 판으로 남는다. 던지지 않는다. */
    void turnBegins(String userId, String sessionId);

    /** {@code outputs/} 의 파일 {@code name} 을 지금 그대로 앞 판으로 남긴다 — {@link #write} 가 스스로 남기지 않는 때에 부른다. */
    void keepVersion(String userId, String sessionId, String name) throws IOException;

    /**
     * 다른 곳에 있던 {@code name} 의 내용을 앞 판으로 남긴다. 이미 남긴 판과 같으면 더하지 않는다.
     *
     * @return 새로 남겼는가. 같은 판이 이미 있었으면 false
     * @throws IllegalArgumentException 상한 초과
     */
    boolean keepVersion(String userId, String sessionId, String name, FileBody body) throws IOException;

    /** 앞 판을 모아 둔 폴더의 파일인가 — {@code name} 은 {@code outputs/...} 꼴이다. */
    static boolean isEarlierVersion(String name) {
        return name.startsWith(OUTPUT_DIR + "/") && EarlierVersions.holds(name.substring(OUTPUT_DIR.length() + 1));
    }

    /** 사람에게 줄 결과인가 — {@value #OUTPUT_DIR}/ 아래에서 남긴 앞 판과 관리용 파일({@link #NOTES_DIR})을 뺀 것이다. */
    static boolean isResult(String name) {
        return name.startsWith(OUTPUT_DIR + "/") && !name.startsWith(OUTPUT_DIR + "/" + NOTES_DIR + "/") && !isEarlierVersion(name);
    }

    /**
     * 도구가 준 결과를 {@value #RESULT_DIR}/ 아래에 쓴다. 같은 이름이면 덮어쓴다.
     *
     * @return 이름이 {@code tool-results/...} 인 항목
     * @throws IllegalArgumentException 상한 초과
     */
    Entry writeResult(String userId, String sessionId, String filename, byte[] bytes) throws IOException;

    /** session 의 파일 전부(풀린 zip 안의 것 포함), 이름순. */
    List<Entry> list(String userId, String sessionId) throws IOException;

    /** 상한이나 쓸 수 없는 이름 때문에 안의 파일이 다 풀리지 않은 zip 의 이름들. */
    Set<String> partlyUnpacked(String userId, String sessionId) throws IOException;

    /** 지금 내용이 사람이 화면에서 손으로 고친 것인 결과 파일들 — {@value #OUTPUT_DIR}/ 아래의 이름. 서버가 다시 뜨면 잊는다. */
    Set<String> editedByPerson(String userId, String sessionId) throws IOException;

    /** 작업 공간의 파일 하나 — session 디렉토리 밖을 가리키는 이름은 없는 것으로 본다. */
    Optional<Path> resolve(String userId, String sessionId, String name);

    /** {@value #OUTPUT_DIR}/ 아래의 파일 하나 — 올린 파일은 여기서 찾지 않는다. */
    Optional<Path> resolveOutput(String userId, String sessionId, String name);

    /** 이름·크기·수정 시각(ms)이 모두 같은 파일만 — 같은 이름으로 다시 쓴 파일을 앞 칩이 내주지 않게. */
    Optional<Path> resolveExact(String userId, String sessionId, String name, long sizeBytes, long modifiedAtMs)
            throws IOException;

    /** {@value #OUTPUT_DIR}/ 아래의 파일 하나를 지운다. 비게 된 폴더는 걷는다. 없으면 false. */
    boolean delete(String userId, String sessionId, String name) throws IOException;

    /**
     * 쓰기 전에 크기를 재 본다 — {@link #put}·{@link #write} 가 던지는 것과 같은 거절이다.
     *
     * @throws IllegalArgumentException 상한 초과
     */
    void requireWithinLimit(String filename, byte[] bytes);

    /** {@link #requireWithinLimit(String, byte[])} 인데 내용이 디스크에 받아 둔 것일 수 있다. */
    void requireWithinLimit(String filename, FileBody body);

    /** 메모리에 통째로 드는 파일 하나의 크기 상한(바이트). 0 이하면 상한이 없다. */
    long maxFileBytes();

    /** 디스크로 흘려 옮기는 파일 {@code name} 의 상한 — {@link #maxFileBytes()} 보다 좁지 않다. 0 이하면 상한이 없다. */
    long maxFileBytes(String name);

    /**
     * 메모리에 통째로 올려야 하는 길에서 파일을 읽는다 — {@code Files.readAllBytes} 대신 쓴다. 디스크의 파일에는 상한이 없을 수 있다.
     *
     * @throws IllegalArgumentException {@link #maxFileBytes()} 를 넘는다
     */
    byte[] readWhole(Path file) throws IOException;

    /** {@code bytes} 를 더 두어도 디스크에 남겨 둘 공간(CW-I21)이 남는가. */
    boolean hasRoomFor(long bytes);

    /**
     * 이 대화의 파일을 지금 썼다고 적는다 — 이 디렉토리를 거치지 않고 읽는 곳(컨테이너의 명령)은 읽은 것이 여기 남지 않아 보존 기간이 그대로
     * 흐른다. 디렉토리가 없으면 만들지 않는다. 던지지 않는다.
     */
    void used(String userId, String sessionId);

    /** 지운 session 의 파일을 지운다. */
    void deleteSession(String userId, String sessionId);

    /** 마지막 활동 뒤 보존 기간이 지난 session 의 파일을 지운다. */
    void sweepExpired();

    /** 도구가 실패 결과에 실을 이유 — 작업 공간의 절대 경로는 가린다. */
    String failureReason(Throwable e);

    /**
     * {@code before} 뒤에 만들거나 바뀐 파일 — {@value #OUTPUT_DIR}/ 아래에서 이름·크기·수정 시각 중 하나가 달라진 것. 남긴 앞 판은 뺀다.
     * 관리용 파일도 든다 — 답에 붙일 것은 {@link #resultsSince} 다.
     */
    static List<Entry> madeSince(List<Entry> before, List<Entry> after) {
        Set<String> seen = new HashSet<>();
        for (Entry e : before) seen.add(fingerprint(e));
        List<Entry> out = new ArrayList<>();
        for (Entry e : after) {
            if (e.name().startsWith(OUTPUT_DIR + "/") && !isEarlierVersion(e.name()) && !seen.contains(fingerprint(e))) out.add(e);
        }
        return out;
    }

    /** {@link #madeSince} 가운데 사람에게 줄 결과 — turn 의 `file` item 은 디렉토리의 내용이 아니라 이 전후 비교가 말한다. */
    static List<Entry> resultsSince(List<Entry> before, List<Entry> after) {
        return madeSince(before, after).stream().filter(e -> isResult(e.name())).toList();
    }

    private static String fingerprint(Entry e) {
        return e.name() + "|" + e.sizeBytes() + "|" + e.modifiedAt().toEpochMilli();
    }
}
