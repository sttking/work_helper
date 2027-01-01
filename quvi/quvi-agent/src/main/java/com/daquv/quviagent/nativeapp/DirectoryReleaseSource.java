package com.daquv.quviagent.nativeapp;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.daquv.quviagent.nativeapp.Release.ReleaseFile;

/**
 * 서버의 디렉토리에서 읽는다 — 안의 폴더 하나가 릴리스 하나고 폴더 이름이 버전이다({@code 1.2.3}, 또는 태그 앞부분을 붙인
 * {@code native-v1.2.3}). 휴대폰 앱의 릴리스는 {@code mobile-v1.2.3} 이다. 폴더에는 그 릴리스의 파일을 그대로 둔다: 설치 파일과 electron-builder 가 만든 갱신 색인·blockmap. 밖으로
 * 나가는 연결이 없다.
 *
 * <p>계약: 파일은 폴더 바로 아래의 일반 파일뿐이고, 실제 경로가 디렉토리 밖이면(밖을 가리키는 링크) 목록에도 열기에도 없다.
 * 열 파일의 이름은 목록에 있던 것이어야 하므로 요청이 준 글자가 경로로 풀리는 일은 없다.
 */
class DirectoryReleaseSource implements ReleaseStore {

    private static final Pattern RANGE = Pattern.compile("bytes=(\\d*)-(\\d*)");

    private final Path root;
    private final String tagPrefix;

    DirectoryReleaseSource(NativeAppSettings settings) {
        this.root = Path.of(settings.directory());
        this.tagPrefix = settings.tagPrefix();
    }

    @Override
    public List<Release> releases() throws IOException {
        if (!Files.isDirectory(root)) {
            throw new IOException("release directory is not readable");
        }
        Path real = root.toRealPath();
        List<Release> found = new ArrayList<>();
        try (Stream<Path> folders = Files.list(real)) {
            for (Path folder : (Iterable<Path>) folders.sorted()::iterator) {
                String name = folder.getFileName().toString();
                if (!Files.isDirectory(folder)) {
                    continue;
                }
                List<ReleaseFile> files = new ArrayList<>();
                try (Stream<Path> inside = Files.list(folder)) {
                    for (Path file : (Iterable<Path>) inside.sorted()::iterator) {
                        if (inside(real, file)) {
                            files.add(new ReleaseFile(name + "/" + file.getFileName(), file.getFileName().toString(), Files.size(file)));
                        }
                    }
                }
                found.add(new Release(name.startsWith(tagPrefix) ? name.substring(tagPrefix.length()) : name, files));
            }
        }
        return found;
    }

    @Override
    public Opened open(String handle, String range) throws IOException {
        int slash = handle.indexOf('/');
        String folder = slash <= 0 ? "" : handle.substring(0, slash);
        String name = slash <= 0 ? "" : handle.substring(slash + 1);
        if (!plain(folder) || !plain(name)) {
            throw new IOException("no such release file");
        }
        Path real = root.toRealPath();
        Path file = real.resolve(folder).resolve(name);
        if (!inside(real, file)) {
            throw new IOException("no such release file");
        }
        BasicFileAttributes attributes = Files.readAttributes(file, BasicFileAttributes.class);
        long size = attributes.size();
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("accept-ranges", "bytes");
        headers.put("last-modified", DateTimeFormatter.RFC_1123_DATE_TIME.format(
                attributes.lastModifiedTime().toInstant().atZone(java.time.ZoneOffset.UTC)));
        long[] bounds = range == null ? null : bounds(range, size);
        if (range != null && bounds != null && bounds.length == 0) {
            headers.put("content-range", "bytes */" + size);
            headers.put("content-length", "0");
            return new Opened(416, headers, InputStream.nullInputStream());
        }
        SeekableByteChannel channel = Files.newByteChannel(file);
        if (bounds == null) {
            headers.put("content-length", Long.toString(size));
            return new Opened(200, headers, Channels.newInputStream(channel));
        }
        channel.position(bounds[0]);
        headers.put("content-range", "bytes " + bounds[0] + "-" + bounds[1] + "/" + size);
        headers.put("content-length", Long.toString(bounds[1] - bounds[0] + 1));
        return new Opened(206, headers, new Limited(Channels.newInputStream(channel), bounds[1] - bounds[0] + 1));
    }

    // 목록이 준 한 칸의 이름 — 경로로 풀릴 글자가 없다.
    private static boolean plain(String part) {
        return !part.isEmpty() && !part.equals(".") && !part.equals("..") && part.indexOf('/') < 0 && part.indexOf('\\') < 0
                && part.indexOf('\0') < 0;
    }

    // 폴더 바로 아래의 일반 파일이고 실제 경로가 디렉토리 안이다.
    private static boolean inside(Path realRoot, Path file) throws IOException {
        return Files.isRegularFile(file) && file.toRealPath().startsWith(realRoot);
    }

    /**
     * 구간 하나의 [처음, 끝](끝 포함). 구간이 여럿이거나 모양이 틀리면 null(전체를 준다), 파일 밖이면 빈 배열(416).
     */
    private static long[] bounds(String range, long size) {
        Matcher m = RANGE.matcher(range.trim());
        if (!m.matches() || (m.group(1).isEmpty() && m.group(2).isEmpty())) {
            return null;
        }
        long first;
        long last;
        if (m.group(1).isEmpty()) {
            long tail = Long.parseLong(m.group(2));
            first = Math.max(0, size - tail);
            last = size - 1;
        } else {
            first = Long.parseLong(m.group(1));
            last = m.group(2).isEmpty() ? size - 1 : Math.min(Long.parseLong(m.group(2)), size - 1);
        }
        return first >= size || first > last ? new long[0] : new long[] {first, last};
    }

    /** 앞에서 {@code limit} 바이트만 읽는다. */
    private static final class Limited extends InputStream {
        private final InputStream in;
        private long left;

        Limited(InputStream in, long limit) {
            this.in = in;
            this.left = limit;
        }

        @Override
        public int read() throws IOException {
            if (left <= 0) {
                return -1;
            }
            int b = in.read();
            if (b >= 0) {
                left--;
            }
            return b;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (left <= 0) {
                return -1;
            }
            int n = in.read(buffer, offset, (int) Math.min(length, left));
            if (n > 0) {
                left -= n;
            }
            return n;
        }

        @Override
        public void close() throws IOException {
            in.close();
        }
    }
}
