package com.daquv.quvi.service.workspace.shell;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.NoSuchFileException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 시험용 메모리 작업 공간. {@code readOnlyPrefix} 아래로의 쓰기·이동·삭제는 {@link ShellFsException} 으로 거절한다 — 호스트가
 * 쓰기 금지 영역을 알리는 꼴. 경로가 정규화되지 않은 채 오면(Shell 이 막지 못했으면) 시험이 드러나도록 던진다.
 */
final class MemoryShellFs implements ShellFs {

    static final String READ_ONLY_MESSAGE = "inputs/ is read-only — write your files under outputs/";

    private final Map<String, byte[]> files = new TreeMap<>();
    private final TreeSet<String> dirs = new TreeSet<>();
    private final Map<String, Instant> times = new TreeMap<>();
    private final String readOnlyPrefix;
    private long clock = 1_700_000_000L;

    MemoryShellFs(String readOnlyPrefix) {
        this.readOnlyPrefix = readOnlyPrefix;
        dirs.add("");
    }

    MemoryShellFs put(String path, String text) {
        return put(path, text.getBytes(StandardCharsets.UTF_8));
    }

    MemoryShellFs put(String path, byte[] bytes) {
        check(path);
        files.put(path, bytes);
        times.put(path, Instant.ofEpochSecond(clock++));
        for (String p = parent(path); !p.isEmpty(); p = parent(p)) dirs.add(p);
        return this;
    }

    String text(String path) {
        byte[] bytes = files.get(path);
        return bytes == null ? null : new String(bytes, StandardCharsets.UTF_8);
    }

    private static String parent(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? "" : path.substring(0, slash);
    }

    private static void check(String path) {
        if (path.startsWith("/") || path.contains("\\") || path.endsWith("/")
                || ("/" + path + "/").contains("/../") || ("/" + path + "/").contains("/./")
                || (!path.isEmpty() && ("/" + path + "/").contains("//"))) {
            throw new IllegalStateException("shell passed an unnormalized path: " + path);
        }
    }

    private void writable(String path) throws ShellFsException {
        if (readOnlyPrefix != null && (path + "/").startsWith(readOnlyPrefix)) throw new ShellFsException(READ_ONLY_MESSAGE);
    }

    @Override
    public boolean exists(String path) {
        check(path);
        return files.containsKey(path) || dirs.contains(path);
    }

    @Override
    public boolean isDirectory(String path) {
        check(path);
        return dirs.contains(path);
    }

    @Override
    public List<String> children(String dir) throws IOException {
        check(dir);
        if (!dirs.contains(dir)) throw new NoSuchFileException(dir);
        String prefix = dir.isEmpty() ? "" : dir + "/";
        TreeSet<String> names = new TreeSet<>();
        for (String p : files.keySet()) if (p.startsWith(prefix) && p.indexOf('/', prefix.length()) < 0) names.add(p.substring(prefix.length()));
        for (String p : dirs) {
            if (!p.isEmpty() && p.startsWith(prefix) && p.indexOf('/', prefix.length()) < 0) names.add(p.substring(prefix.length()));
        }
        return new ArrayList<>(names);
    }

    @Override
    public byte[] read(String path) throws IOException {
        check(path);
        byte[] bytes = files.get(path);
        if (bytes == null) throw new NoSuchFileException(path);
        return bytes.clone();
    }

    @Override
    public long size(String path) throws IOException {
        return read(path).length;
    }

    @Override
    public Instant modified(String path) throws IOException {
        check(path);
        Instant t = times.get(path);
        if (t == null) throw new NoSuchFileException(path);
        return t;
    }

    @Override
    public void write(String path, byte[] bytes) throws IOException {
        check(path);
        writable(path);
        if (dirs.contains(path)) throw new ShellFsException("is a directory");
        put(path, bytes);
    }

    @Override
    public void mkdirs(String dir) throws IOException {
        check(dir);
        writable(dir);
        for (String p = dir; !p.isEmpty(); p = parent(p)) dirs.add(p);
        times.put(dir, Instant.ofEpochSecond(clock++));
    }

    @Override
    public void move(String from, String to) throws IOException {
        check(from);
        check(to);
        writable(from);
        writable(to);
        if (files.containsKey(from)) {
            put(to, files.remove(from));
            times.remove(from);
            return;
        }
        if (!dirs.contains(from)) throw new NoSuchFileException(from);
        for (String p : new ArrayList<>(files.keySet())) {
            if (p.startsWith(from + "/")) put(to + p.substring(from.length()), files.remove(p));
        }
        for (String d : new ArrayList<>(dirs)) {
            if (d.equals(from) || d.startsWith(from + "/")) {
                dirs.remove(d);
                dirs.add(to + d.substring(from.length()));
            }
        }
        for (String p = parent(to); !p.isEmpty(); p = parent(p)) dirs.add(p);
    }

    @Override
    public void delete(String path) throws IOException {
        check(path);
        writable(path);
        if (files.remove(path) != null) {
            times.remove(path);
            return;
        }
        if (!dirs.contains(path) || path.isEmpty()) throw new NoSuchFileException(path);
        if (!children(path).isEmpty()) throw new ShellFsException("directory not empty");
        dirs.remove(path);
    }
}
