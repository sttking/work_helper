package com.daquv.quviagent.sandbox;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 시험이 쓰는 볼륨 — 파일을 메모리에 두고, 컨테이너가 쓰고 지우는 일({@link #containerWrites})을 흉내 낸다. */
final class FakeVolumeFiles implements VolumeFiles {

    /** 볼륨의 파일 — 이름 → 내용. */
    final Map<String, byte[]> files = new LinkedHashMap<>();
    private final Map<String, Long> version = new LinkedHashMap<>();
    private long clock;
    final List<String> calls = new ArrayList<>();
    final List<List<String>> uploaded = new ArrayList<>();
    final List<List<String>> removedBy = new ArrayList<>();
    boolean down;
    boolean takeFails;

    @Override
    public synchronized Listing list(String container) throws IOException {
        calls.add("list");
        check();
        return new Listing(listing(), Set.of(), Map.of(), true);
    }

    @Override
    public synchronized Listing listLogin(String container, String leaf) throws IOException {
        calls.add("listLogin");
        check();
        Map<String, String> out = all();
        out.keySet().removeIf(name -> !name.startsWith(".orchestrator/" + leaf + "/"));
        return new Listing(out, Set.of(), Map.of(), true);
    }

    @Override
    public synchronized Map<String, String> put(String volume, String user, List<Upload> uploads, List<String> removed)
            throws IOException {
        calls.add("put");
        check();
        uploaded.add(uploads.stream().map(Upload::name).toList());
        removedBy.add(List.copyOf(removed));
        for (Upload u : uploads) {
            files.put(u.name(), Files.readAllBytes(u.file()));
            version.put(u.name(), ++clock);
        }
        for (String name : removed) {
            files.remove(name);
        }
        return listing();
    }

    @Override
    public synchronized void take(String container, Collection<String> names, FileSink sink) throws IOException {
        calls.add("take");
        check();
        if (takeFails) {
            throw new IOException("docker exec (take) failed");
        }
        for (String name : names) {
            byte[] content = files.get(name);
            if (content != null) {
                try (InputStream in = new ByteArrayInputStream(content)) {
                    sink.file(name, content.length, in);
                }
            }
        }
    }

    /** 컨테이너 안의 코드가 파일을 썼다. */
    synchronized void containerWrites(String name, String content) {
        files.put(name, content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        version.put(name, ++clock);
    }

    synchronized void containerRemoves(String name) {
        files.remove(name);
    }

    private void check() throws IOException {
        if (down) {
            throw new IOException("docker is not running");
        }
    }

    private Map<String, String> listing() {
        Map<String, String> out = all();
        out.keySet().removeIf(name -> name.startsWith(".orchestrator/"));
        return out;
    }

    private Map<String, String> all() {
        Map<String, String> out = new LinkedHashMap<>();
        files.forEach((name, bytes) -> out.put(name, bytes.length + "|" + version.getOrDefault(name, 0L)));
        return out;
    }
}
