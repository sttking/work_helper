package com.daquv.quviagent.sandbox;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.SequenceInputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.archivers.tar.TarConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@link VolumeFiles} 를 docker 의 {@code exec}·{@code run} 표준 입출력 위의 tar 로 구현한다. 올릴 때는 볼륨을 쓰는 한 번짜리
 * 컨테이너({@link ContainerArgs#volumeWrite})가, 꺼낼 때는 샌드박스 컨테이너의 {@code tar} 가 받는다. 데몬이 같은 박스든 다른
 * 박스든 같은 길이다.
 *
 * <p>계약: 꺼내는 tar 는 모델의 코드가 쓴 파일에서 나온다 — 일반 파일 항목 가운데 달라고 한 이름만 받고 나머지(링크·장치·딴 이름)는
 * 버린다.
 */
final class DockerVolumeFiles implements VolumeFiles {

    private static final Logger log = LoggerFactory.getLogger(DockerVolumeFiles.class);
    private static final Duration LIST_TIMEOUT = Duration.ofSeconds(60);
    // 이미지가 없으면 한 번짜리 컨테이너가 내려받는다.
    private static final Duration WRITE_TIMEOUT = Duration.ofMinutes(10);
    private static final Duration TAKE_TIMEOUT = Duration.ofMinutes(5);
    // 한 번에 꺼내는 tar 의 크기 상한 — 이 JVM 의 임시 디스크에 잠깐 놓인다.
    static final long TAKE_LIMIT_BYTES = 512L * 1024 * 1024;

    private final Docker docker;
    private final SandboxSettings settings;

    DockerVolumeFiles(Docker docker, SandboxSettings settings) {
        this.docker = docker;
        this.settings = settings;
    }

    @Override
    public Listing list(String container) throws IOException {
        return listing(ContainerArgs.execList(container));
    }

    @Override
    public Listing listLogin(String container, String leaf) throws IOException {
        return listing(ContainerArgs.execListLogin(container, leaf));
    }

    private Listing listing(List<String> command) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DockerResult r = docker.stream(command, InputStream.nullInputStream(), out, LIST_TIMEOUT);
        if (!r.ok()) {
            throw new IOException("docker exec (list) failed: " + r.output());
        }
        Listing listing = parseList(out.toByteArray());
        if (!listing.whole() && listing.files().isEmpty() && listing.unread().isEmpty() && listing.misnamed().isEmpty()) {
            throw new IOException("docker exec (list) read nothing: " + r.output());
        }
        return listing;
    }

    @Override
    public Map<String, String> put(String volume, String user, List<Upload> uploads, List<String> removed)
            throws IOException {
        long[] ids = ids(user);
        byte[] removeList = removed.isEmpty() ? new byte[0]
                : (String.join("\n", removed) + "\n").getBytes(StandardCharsets.UTF_8);
        Path tar = Files.createTempFile("quring-sbx-put-", ".tar");
        try {
            writeTar(tar, ids, uploads);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            DockerResult r;
            try (InputStream in = new SequenceInputStream(new ByteArrayInputStream(removeList), Files.newInputStream(tar))) {
                r = docker.stream(ContainerArgs.volumeWrite(volume, settings, ids[0], ids[1], removeList.length), in, out,
                        WRITE_TIMEOUT);
            }
            if (!r.ok()) {
                throw new IOException("docker run (volume write) failed: " + r.output());
            }
            return parseList(out.toByteArray()).files();
        } finally {
            Files.deleteIfExists(tar);
        }
    }

    @Override
    public void take(String container, Collection<String> names, FileSink sink) throws IOException {
        if (names.isEmpty()) {
            return;
        }
        Set<String> wanted = new LinkedHashSet<>(names);
        byte[] request = (String.join("\n", wanted) + "\n").getBytes(StandardCharsets.UTF_8);
        Path tar = Files.createTempFile("quring-sbx-take-", ".tar");
        try {
            DockerResult r;
            try (OutputStream out = new LimitedOutput(Files.newOutputStream(tar), TAKE_LIMIT_BYTES)) {
                r = docker.stream(ContainerArgs.execTake(container), new ByteArrayInputStream(request), out, TAKE_TIMEOUT);
            }
            // 1 은 tar 가 읽는 중에 바뀐 파일이 있다는 경고다 — 받은 것은 쓴다.
            if (r.timedOut() || r.exitCode() < 0 || r.exitCode() > 1) {
                throw new IOException("docker exec (take) failed: " + r.output());
            }
            Set<String> seen = new HashSet<>();
            try (TarArchiveInputStream in = new TarArchiveInputStream(Files.newInputStream(tar), "UTF-8")) {
                for (TarArchiveEntry e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                    String name = e.getName();
                    if (!isRegular(e) || !wanted.contains(name) || !seen.add(name)) {
                        continue;
                    }
                    sink.file(name, e.getSize(), in);
                }
            }
        } finally {
            Files.deleteIfExists(tar);
        }
    }

    // 올리는 tar — 폴더 항목도 명시한다(암시된 폴더는 한 번짜리 컨테이너의 root 것이 된다). 소유자는 이름이 정한다: outputs/ 와
    // 홈(.orchestrator/) 아래는 컨테이너 사용자의 것이고, 그 밖 — 사람이 올린 원본과 거기서 뽑은 글 — 은 root 의 읽기 전용이다.
    private static void writeTar(Path tar, long[] ids, List<Upload> uploads) throws IOException {
        try (TarArchiveOutputStream out = new TarArchiveOutputStream(Files.newOutputStream(tar), "UTF-8")) {
            out.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
            out.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX);
            Set<String> folders = new HashSet<>();
            for (Upload u : uploads) {
                int slash = -1;
                while ((slash = u.name().indexOf('/', slash + 1)) > 0) {
                    String folder = u.name().substring(0, slash + 1);
                    if (folders.add(folder)) {
                        TarArchiveEntry dir = new TarArchiveEntry(folder);
                        dir.setMode(0755);
                        dir.setUserId(owned(folder) ? ids[0] : 0);
                        dir.setGroupId(owned(folder) ? ids[1] : 0);
                        out.putArchiveEntry(dir);
                        out.closeArchiveEntry();
                    }
                }
                TarArchiveEntry entry = new TarArchiveEntry(u.name());
                entry.setSize(u.size());
                boolean own = owned(u.name());
                entry.setMode(own ? 0644 : 0444);
                entry.setUserId(own ? ids[0] : 0);
                entry.setGroupId(own ? ids[1] : 0);
                entry.setModTime(u.modifiedMillis());
                out.putArchiveEntry(entry);
                try (InputStream in = Files.newInputStream(u.file())) {
                    long copied = in.transferTo(out);
                    if (copied != u.size()) {
                        throw new IOException("a workspace file changed while it was being sent");
                    }
                }
                out.closeArchiveEntry();
            }
            out.finish();
        }
    }

    private static boolean owned(String name) {
        return name.startsWith(ContainerArgs.OUTPUT_DIR + "/") || name.startsWith(ContainerArgs.ORCHESTRATOR_DIR + "/");
    }

    // 링크·장치·폴더는 일반 파일이 아니다 — 모델의 코드가 만든 tar 에서 파일 말고는 받지 않는다.
    private static boolean isRegular(TarArchiveEntry e) {
        return e.getLinkFlag() == TarConstants.LF_NORMAL || e.getLinkFlag() == TarConstants.LF_OLDNORM;
    }

    private static long[] ids(String user) throws IOException {
        String[] parts = user.split(":", -1);
        try {
            if (parts.length == 2) {
                return new long[] {Long.parseLong(parts[0]), Long.parseLong(parts[1])};
            }
        } catch (NumberFormatException e) {
            // 아래에서 함께 거절한다.
        }
        throw new SandboxUnavailableException("quvi.agent.sandbox.user must be a numeric uid:gid");
    }

    // NUL 로 끊은 이름·크기·수정 시각. 디코드가 깨진 이름은 돌려받지 못하므로 files 가 아니라 misnamed 에 둔다.
    static Listing parseList(byte[] raw) {
        Map<String, String> out = new LinkedHashMap<>();
        Set<String> unread = new LinkedHashSet<>();
        Map<String, String> misnamed = new TreeMap<>();
        boolean whole = true;
        // 이름의 바이트를 잃지 않게 한 바이트를 한 글자로 끊고, 이름만 UTF-8 로 읽는다.
        String text = new String(raw, StandardCharsets.ISO_8859_1);
        String[] parts = text.split("\0", -1);
        for (int i = 0; i + 2 < parts.length; i += 3) {
            byte[] nameBytes = parts[i].getBytes(StandardCharsets.ISO_8859_1);
            String name = new String(nameBytes, StandardCharsets.UTF_8);
            boolean read = !"-".equals(parts[i + 1]);
            boolean unnameable = name.indexOf('�') >= 0 || name.chars().anyMatch(Character::isISOControl);
            if (name.isEmpty() || unnameable && !read) {
                whole &= read;
                continue;
            }
            if (!read) {
                unread.add(name);
                continue;
            }
            try {
                long size = Long.parseLong(parts[i + 1]);
                String token = size + "|" + parts[i + 2];
                if (unnameable) {
                    misnamed.put(readable(nameBytes), token);
                } else {
                    out.put(name, token);
                }
            } catch (NumberFormatException e) {
                log.debug("[sandbox] 볼륨 목록의 한 줄을 읽지 못했다");
            }
        }
        return new Listing(out, unread, misnamed, whole);
    }

    // 읽히는 글자는 그대로 두고 UTF-8 이 아닌 바이트와 제어 문자만 \xNN 으로 적는다 — 서로 다른 파일이 같은 이름으로 보이지 않는다.
    private static String readable(byte[] name) {
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder();
        ByteBuffer in = ByteBuffer.wrap(name);
        CharBuffer chars = CharBuffer.allocate(name.length * 4);
        for (CoderResult r = decoder.decode(in, chars, true); r.isError(); r = decoder.decode(in, chars, true)) {
            for (int i = 0; i < r.length(); i++) {
                chars.put(String.format("\\x%02x", in.get() & 0xff));
            }
        }
        StringBuilder out = new StringBuilder();
        chars.flip().chars().forEach(c -> out.append(Character.isISOControl(c) ? String.format("\\x%02x", c) : String.valueOf((char) c)));
        return out.toString();
    }

    private static final class LimitedOutput extends OutputStream {
        private final OutputStream inner;
        private long left;

        LimitedOutput(OutputStream inner, long limit) {
            this.inner = inner;
            this.left = limit;
        }

        @Override
        public void write(int b) throws IOException {
            charge(1);
            inner.write(b);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            charge(len);
            inner.write(b, off, len);
        }

        private void charge(int n) throws IOException {
            left -= n;
            if (left < 0) {
                throw new IOException("the files coming out of the sandbox are over " + TAKE_LIMIT_BYTES + " bytes");
            }
        }

        @Override
        public void close() throws IOException {
            inner.close();
        }
    }
}
