package com.daquv.quviagent.sandbox;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.daquv.quviagent.workspace.BroughtResults;
import com.daquv.quviagent.workspace.FileBody;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.Workspace;

/**
 * 대화의 작업 공간(이 JVM 의 디렉토리)과 docker 볼륨 사이의 파일 맞춤. 일 하기 전에 바뀐 파일을 볼륨으로 넣고({@link #push}),
 * 일이 끝나면 컨테이너가 {@code outputs/} 에 쓴 것을 작업 공간으로 꺼낸다({@link #pull}). 이긴 쪽은 늘 같다 — 올린 파일과 작업
 * 공간 쪽 쓰기는 작업 공간이, 컨테이너가 {@code outputs/} 에 쓴 것은 볼륨이 가져간다.
 *
 * <p>계약: 마지막으로 맞춘 모습은 이 인스턴스의 메모리에만 있다. 없으면(기동 직후) 볼륨의 목록과 견줘 같은
 * 크기의 파일을 이미 맞은 것으로 치고 시작한다 — 그때 {@code outputs/} 에서 다른 것은 볼륨 쪽이 이긴다(컨테이너가 쓴 것이 아직 안
 * 나왔을 수 있다). 다른 세션의 새 판이 앞 판을 밀어낸 자리는 예외다: 볼륨의 것이 앞 판일 수 있어 작업 공간 쪽이 이기고, 볼륨에 있던
 * 내용은 앞 판들 곁에 남긴다({@link BroughtResults}). 사람이 손으로 저장한 것이 서 있는 자리도 그렇다. 한 대화의 맞춤은 한 번에 하나다.
 */
final class WorkspaceSync {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceSync.class);
    private static final int UNREAD_NAMED = 5;
    private static final int MISNAMED_TOLD = 5;
    private static final String OUT = Workspace.OUTPUT_DIR + "/";

    private record Synced(String volumeToken, String localToken) {
    }

    private final Workspace files;
    private final VolumeFiles volume;
    private final BroughtResults results;
    private final Map<String, Map<String, Synced>> state = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> unreadLogged = new ConcurrentHashMap<>();
    private final Map<String, Object> locks = new ConcurrentHashMap<>();

    WorkspaceSync(Workspace files, VolumeFiles volume) {
        this.files = files;
        this.volume = volume;
        this.results = new BroughtResults(files);
    }

    /** 이 대화의 맞춤 기억을 버린다 — 볼륨이 새로 났거나 지워졌다. 다음 맞춤은 볼륨의 목록에서 시작한다. */
    void forget(String sessionId) {
        state.remove(sessionId);
        unreadLogged.remove(sessionId);
    }

    /**
     * 방금 만든 볼륨을 쓸 수 있게 갖추고 작업 공간의 파일을 모두 넣는다 — 볼륨이 새로 났으니 기억도 새로 시작한다. 있던 볼륨에는 부르지
     * 않는다({@link #reopen}): 컨테이너가 쓰고 아직 나오지 않은 것을 덮는다.
     */
    void seed(String userId, String sessionId, String volumeName, String user) throws IOException {
        synchronized (lock(sessionId)) {
            // 넣다가 실패하면 반쯤 쓰인 볼륨이 남는다 — 빈 기억을 두어 다음 push 가 볼륨을 믿지 않고 모두 다시 넣게 한다.
            state.put(sessionId, new HashMap<>());
            List<Workspace.Entry> local = files.list(userId, sessionId);
            Map<String, String> listing = volume.put(volumeName, user, uploads(userId, sessionId, local), List.of());
            Map<String, Synced> st = new HashMap<>();
            for (Workspace.Entry e : local) {
                String token = listing.get(e.name());
                if (token != null) {
                    st.put(e.name(), new Synced(token, tokenOf(e)));
                }
            }
            state.put(sessionId, st);
        }
    }

    /**
     * 있던 볼륨 위에 컨테이너를 새로 만들기 전에 볼륨을 쓸 수 있게만 갖춘다. 파일은 컨테이너가 뜬 뒤의 맞춤이 옮긴다 — 기억이 있으면 그
     * 기억에서, 없으면 볼륨의 목록에서 시작한다.
     */
    void reopen(String volumeName, String user) throws IOException {
        volume.put(volumeName, user, List.of(), List.of());
    }

    /** 일하기 전에 — 작업 공간에서 바뀐 파일을 볼륨에 넣고 지워진 것을 지운다. 바뀐 것이 없으면 docker 를 부르지 않는다. */
    void push(String userId, String sessionId, String container, String volumeName, String user, List<NotBrought> notes)
            throws IOException {
        push(userId, sessionId, container, volumeName, user, notes, false);
    }

    /** @param uploadsOnly 올린 파일을 넣기만 한다 — {@code outputs/} 의 것과 지워진 것은 다음 맞춤이 옮긴다 */
    void push(String userId, String sessionId, String container, String volumeName, String user, List<NotBrought> notes,
              boolean uploadsOnly) throws IOException {
        // 넣을 것이 없어도 적는다 — 명령은 볼륨의 사본을 읽는다.
        files.used(userId, sessionId);
        synchronized (lock(sessionId)) {
            if (!state.containsKey(sessionId)) {
                begin(userId, sessionId, container, notes);
            }
            Map<String, Synced> st = state.get(sessionId);
            List<Workspace.Entry> local = files.list(userId, sessionId);
            Map<String, Workspace.Entry> byName = new LinkedHashMap<>();
            List<Workspace.Entry> changed = new ArrayList<>();
            for (Workspace.Entry e : local) {
                byName.put(e.name(), e);
                if (uploadsOnly && e.name().startsWith(Workspace.OUTPUT_DIR + "/")) {
                    continue;
                }
                Synced s = st.get(e.name());
                if (s == null || !s.localToken().equals(tokenOf(e))) {
                    changed.add(e);
                }
            }
            List<String> removed = new ArrayList<>();
            for (String name : st.keySet()) {
                if (!uploadsOnly && !byName.containsKey(name)) {
                    removed.add(name);
                }
            }
            if (changed.isEmpty() && removed.isEmpty()) {
                return;
            }
            Map<String, String> listing = volume.put(volumeName, user, uploads(userId, sessionId, changed), removed);
            removed.forEach(st::remove);
            for (Workspace.Entry e : changed) {
                String token = listing.get(e.name());
                if (token == null) {
                    st.remove(e.name());
                } else {
                    st.put(e.name(), new Synced(token, tokenOf(e)));
                }
            }
        }
    }

    /**
     * 일이 끝난 뒤 — 컨테이너가 {@code outputs/} 에 쓰거나 지운 것을 작업 공간에 반영한다. 꺼내지 못한 파일은 이유를 한 줄씩
     * {@code notes} 에 적는다(모델과 사람에게 간다 — 경로·docker 의 말은 싣지 않는다).
     */
    void pull(String userId, String sessionId, String container, List<NotBrought> notes) throws IOException {
        // 오래 돈 일은 끝난 때가 마지막 사용이다.
        files.used(userId, sessionId);
        synchronized (lock(sessionId)) {
            Map<String, Synced> st = state.get(sessionId);
            if (st == null) {
                // push 없이 먼저 불릴 수 있다(띄워 둔 명령의 확인) — 빈 기억으로 시작하면 다음 push 가 볼륨의 것을 덮는다.
                begin(userId, sessionId, container, notes);
                return;
            }
            pullFrom(userId, sessionId, container, listed(sessionId, container), st, false, Set.of(), notes);
        }
    }

    // 맞춤 기억이 없을 때 — 볼륨의 목록과 견줘 기준을 세우고, outputs/ 에서 다른 것은 볼륨 쪽을 가져온다.
    private void begin(String userId, String sessionId, String container, List<NotBrought> notes) throws IOException {
        VolumeFiles.Listing listed = listed(sessionId, container);
        Map<String, String> listing = listed.files();
        Set<String> byPerson = byPerson(userId, sessionId);
        Set<String> replaced = results.replacements(userId, sessionId);
        // 사람의 것은 아래 pullFrom 이 견주고 갈무리하고 알린다.
        replaced.removeAll(byPerson);
        // 기억을 세우기 전에 한다 — 꺼내다 실패하면 다음 맞춤이 처음부터 다시 한다.
        Set<String> inStep = keepWhatTheVolumeHad(userId, sessionId, container, listing, replaced, notes);
        Map<String, Synced> st = new HashMap<>();
        for (Workspace.Entry e : files.list(userId, sessionId)) {
            String token = listing.get(e.name());
            if (replaced.contains(e.name()) && !inStep.contains(e.name())) {
                continue;
            }
            if (token != null && byPerson.contains(e.name())) {
                // 크기가 같아도 사람이 고치기 전의 것일 수 있다 — 맞은 것으로 치지 않는다.
                continue;
            }
            if (token != null && VolumeFiles.sizeOf(token) == e.sizeBytes()) {
                st.put(e.name(), new Synced(token, tokenOf(e)));
            } else if (token == null && e.name().startsWith(OUT) && !listed.covers(e.name())) {
                // 볼륨에 무엇이 있는지 모른다 — 컨테이너가 쓴 것을 다음 push 가 덮지 않게 둔다. 빈 표지라 보이면 가져온다.
                st.put(e.name(), new Synced("", tokenOf(e)));
            }
        }
        pullFrom(userId, sessionId, container, listed, st, true, replaced, notes);
        // 꺼내다 실패하면 기억을 남기지 않는다 — 남기면 다음 push 가 갈무리하지 못한 볼륨의 것을 덮는다.
        state.put(sessionId, st);
    }

    private Set<String> byPerson(String userId, String sessionId) throws IOException {
        return files.editedByPerson(userId, sessionId).stream().map(n -> OUT + n).collect(Collectors.toSet());
    }

    private VolumeFiles.Listing listed(String sessionId, String container) throws IOException {
        VolumeFiles.Listing listing = volume.list(container);
        Set<String> before = unreadLogged.getOrDefault(sessionId, Set.of());
        if (!listing.unread().isEmpty() && !listing.unread().equals(before)) {
            log.warn("[sandbox] {} 의 볼륨에서 읽지 못하는 {}곳을 건너뛰었다: {}", sessionId, listing.unread().size(),
                    listing.unread().stream().limit(UNREAD_NAMED).toList());
        }
        if (listing.unread().isEmpty()) {
            unreadLogged.remove(sessionId);
        } else {
            unreadLogged.put(sessionId, listing.unread());
        }
        if (!listing.whole()) {
            log.warn("[sandbox] {} 의 볼륨 목록이 온전하지 않다 — 읽은 것만 맞춘다", sessionId);
        }
        return listing;
    }

    // 크기가 같아도 앞 판일 수 있어 내용으로 견준다. @return 볼륨의 내용이 작업 공간과 같은 것
    private Set<String> keepWhatTheVolumeHad(String userId, String sessionId, String container, Map<String, String> listing,
                                             Set<String> replaced, List<NotBrought> notes) throws IOException {
        Set<String> inStep = new HashSet<>();
        List<String> look = replaced.stream().filter(listing::containsKey).toList();
        if (look.isEmpty()) {
            return inStep;
        }
        volume.take(container, look, (name, size, content) -> {
            if (leftThere(name, size, content, listing, notes)) {
                return;
            }
            Path taken = files.receive(content, 0);
            try {
                FileBody there = FileBody.of(taken);
                Optional<Path> here = files.resolve(userId, sessionId, name);
                if (here.isPresent() && there.sameAs(here.get())) {
                    inStep.add(name);
                } else {
                    results.keepEarlier(userId, sessionId, name, there);
                }
            } finally {
                Files.deleteIfExists(taken);
            }
        });
        return inStep;
    }

    private void pullFrom(String userId, String sessionId, String container, VolumeFiles.Listing listed,
                          Map<String, Synced> st, boolean preferVolume, Set<String> replaced, List<NotBrought> notes) throws IOException {
        Map<String, String> listing = listed.files();
        listed.unread().stream().filter(name -> (name + "/").startsWith(OUT))
                .forEach(name -> notes.add(new NotBrought(name, NotBrought.Reason.UNREADABLE, 0, 0, "")));
        tellMisnamed(listed.misnamed(), notes);
        if (!listed.whole()) {
            notes.add(NotBrought.unavailable());
        }
        Map<String, String> local = new HashMap<>();
        for (Workspace.Entry e : files.list(userId, sessionId)) {
            local.put(e.name(), tokenOf(e));
        }
        List<String> take = new ArrayList<>();
        List<String> both = new ArrayList<>();
        Set<String> byPerson = byPerson(userId, sessionId);
        for (Map.Entry<String, String> v : listing.entrySet()) {
            String name = v.getKey();
            if (!name.startsWith(OUT)) {
                continue;
            }
            Synced s = st.get(name);
            if (s != null && s.volumeToken().equals(v.getValue())) {
                continue;
            }
            String here = local.get(name);
            // 작업 공간 쪽도 그새 바뀌었으면 그쪽이 이긴다 — 다음 push 가 볼륨을 덮는다.
            // 볼륨의 것과 맞춘 적이 없으면 사람이 저장한 것이 이긴다.
            boolean personFirst = byPerson.contains(name) && (s == null || s.volumeToken().isEmpty());
            boolean localChanged = here != null && (personFirst
                    || (s == null ? !preferVolume || replaced.contains(name) : !s.localToken().equals(here)));
            if (localChanged) {
                // 작업 공간 쪽을 바꾼 것이 에이전트의 다른 도구면 나중 것이 그 도구의 것이다 — 사람의 것일 때만 갈무리하고 알린다.
                if (byPerson.contains(name)) {
                    both.add(name);
                }
                continue;
            }
            if (!keepsItsName(name)) {
                notes.add(new NotBrought(name, NotBrought.Reason.NAME, VolumeFiles.sizeOf(v.getValue()), 0, v.getValue()));
                continue;
            }
            take.add(name);
        }
        // 받기 시작한 것이 아니라 끝을 본 것 — 작업 공간에 쓰다 실패한 파일은 여기 없어 아래에서 알린다.
        Set<String> settled = new HashSet<>();
        VolumeFiles.FileSink bring = (name, size, content) -> {
            if (leftThere(name, size, content, listing, notes)) {
                settled.add(name);
                return;
            }
            Path taken = files.receive(content, 0);
            try {
                Workspace.Entry written = files.write(userId, sessionId, name, FileBody.of(taken));
                st.put(name, new Synced(listing.get(name), tokenOf(written)));
                settled.add(name);
            } catch (IllegalArgumentException e) {
                notes.add(new NotBrought(name, NotBrought.Reason.REFUSED, size, 0, listing.get(name)));
                settled.add(name);
            } finally {
                Files.deleteIfExists(taken);
            }
        };
        try {
            volume.take(container, take, bring);
        } catch (IOException e) {
            // 여는 중에는 넘기지 않는다 — 가져오지 못한 것을 바로 뒤의 push 가 덮는다.
            if (preferVolume) {
                throw e;
            }
            log.warn("[sandbox] {} 의 결과 파일을 꺼내지 못했다: {}", sessionId, e.toString());
            take.stream().filter(name -> !settled.contains(name)).forEach(name -> notes.add(
                    new NotBrought(name, NotBrought.Reason.UNAVAILABLE, 0, 0, listing.get(name))));
        }
        if (!both.isEmpty()) {
            volume.take(container, both, (name, size, content) -> {
                if (leftThere(name, size, content, listing, notes)) {
                    return;
                }
                Path taken = files.receive(content, 0);
                try {
                    FileBody there = FileBody.of(taken);
                    Optional<Path> here = files.resolve(userId, sessionId, name);
                    if (here.isPresent() && there.sameAs(here.get())) {
                        st.put(name, new Synced(listing.get(name), local.get(name)));
                        return;
                    }
                    boolean added = files.keepVersion(userId, sessionId, name, there);
                    // 기억이 없을 때 이미 남은 판과 같으면 사람이 고치기 전의 사본이다 — 컨테이너가 쓴 것이 아니라 알릴 것이 없다.
                    if (added || !preferVolume) {
                        notes.add(new NotBrought(name, NotBrought.Reason.CHANGED_BY_PERSON, size, 0, listing.get(name)));
                    }
                    // 볼륨의 판은 여기서 갈무리했다 — 다음 push 가 덮기 전에 다시 맞추어도 또 알리지 않는다.
                    // 볼륨의 것을 본 적이 없으면 맞춘 적이 없다 — 빈 값이라 다음 push 가 작업 공간의 것을 넣는다.
                    Synced before = st.get(name);
                    st.put(name, new Synced(listing.get(name), before == null || before.volumeToken().isEmpty() ? "" : before.localToken()));
                } finally {
                    Files.deleteIfExists(taken);
                }
            });
        }
        // 컨테이너가 지운 것 — 작업 공간 쪽이 그새 바뀌지 않았을 때만 지운다.
        for (Map.Entry<String, Synced> s : new ArrayList<>(st.entrySet())) {
            String name = s.getKey();
            if (!name.startsWith(OUT) || listing.containsKey(name) || !listed.covers(name)) {
                continue;
            }
            String here = local.get(name);
            // 표지가 비었으면 볼륨에 있는 것을 본 적이 없다 — 지운 것이 아니라 아직 안 간 것이다.
            if (here != null && here.equals(s.getValue().localToken()) && !s.getValue().volumeToken().isEmpty()) {
                files.delete(userId, sessionId, name);
            }
            st.remove(name);
        }
        log.debug("[sandbox] {} 에서 {}개를 꺼냈다", sessionId, take.size());
    }

    // 옛 zip 하나를 풀면 수백 개일 수 있다 — 앞의 몇 개만 이름을 대고 나머지는 수로 적는다.
    private static void tellMisnamed(Map<String, String> misnamed, List<NotBrought> notes) {
        List<Map.Entry<String, String>> left = misnamed.entrySet().stream().filter(e -> e.getKey().startsWith(OUT)).toList();
        left.stream().limit(MISNAMED_TOLD).forEach(e -> notes.add(new NotBrought(e.getKey(), NotBrought.Reason.NAME,
                VolumeFiles.sizeOf(e.getValue()), 0, e.getValue())));
        if (left.size() > MISNAMED_TOLD) {
            List<Map.Entry<String, String>> rest = left.subList(MISNAMED_TOLD, left.size());
            notes.add(new NotBrought(OUT + "… (+" + rest.size() + ")", NotBrought.Reason.NAME, 0, 0, String.valueOf(rest.hashCode()),
                    rest.size()));
        }
    }

    private boolean leftThere(String name, long size, InputStream content, Map<String, String> listing,
                             List<NotBrought> notes) throws IOException {
        long max = files.maxFileBytes(name);
        boolean over = max > 0 && size > max;
        if (!over && files.hasRoomFor(size)) {
            return false;
        }
        content.skipNBytes(size);
        notes.add(new NotBrought(name, over ? NotBrought.Reason.TOO_LARGE : NotBrought.Reason.NO_ROOM, size, over ? max : 0,
                listing.get(name)));
        return true;
    }

    // 작업 공간이 이름을 바꾸지 않는 파일만 오간다 — 바꾸면 볼륨의 이름과 어긋나 다음 push 가 사본을 하나 더 만든다.
    private static boolean keepsItsName(String name) {
        try {
            return (OUT + SessionWorkspaceService.outputPath(name)).equals(name);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private List<VolumeFiles.Upload> uploads(String userId, String sessionId, List<Workspace.Entry> entries) {
        List<VolumeFiles.Upload> out = new ArrayList<>();
        for (Workspace.Entry e : entries) {
            files.resolve(userId, sessionId, e.name()).ifPresent(path -> out.add(
                    new VolumeFiles.Upload(e.name(), path, e.sizeBytes(), e.modifiedAt().toEpochMilli())));
        }
        return out;
    }

    private static String tokenOf(Workspace.Entry e) {
        return e.sizeBytes() + "|" + e.modifiedAt().toEpochMilli();
    }

    private Object lock(String sessionId) {
        return locks.computeIfAbsent(sessionId, k -> new Object());
    }
}
