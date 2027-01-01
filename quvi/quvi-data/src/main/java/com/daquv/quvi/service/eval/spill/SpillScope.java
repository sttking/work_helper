package com.daquv.quvi.service.eval.spill;

import lombok.extern.slf4j.Slf4j;
import org.springframework.util.FileSystemUtils;
import org.springframework.util.unit.DataSize;

import javax.crypto.Cipher;
import javax.crypto.CipherOutputStream;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.ShortBufferException;
import javax.crypto.spec.IvParameterSpec;
import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * 한 채점의 결과 행이 사는 범위 — 힙 예산(칸 수)과 디스크 상한을 함께 쥔다. 닫으면 이 범위에서 쓴 파일이 모두
 * 지워진다. 파일은 이 범위의 메모리에만 있는 키로 암호화된다.
 *
 * <p>계약: 한 채점 스레드 안에서만 쓴다. 닫은 뒤 이 범위의 spool 을 읽으면 던진다 — 범위 밖으로 낼 행은 닫기
 * 전에 {@link RetainedRows} 로 옮긴다.
 */
@Slf4j
public final class SpillScope implements AutoCloseable {

    static final String DIR_PREFIX = "quvi-grading-";

    private static final String CIPHER = "AES/CTR/NoPadding";
    private static final SecureRandom RANDOM = new SecureRandom();

    // null 이면 디스크로 가지 않는다 — 예산을 넘어도 힙에 둔다(spill 경로를 정하지 않은 배포의 종전 동작).
    private final Path baseDir;
    private final long heapBudgetCells;
    private final long maxBytes;

    private long heapCells;
    private long bytes;
    private Path dir;
    private int fileSeq;
    // 결과 행은 민감 컬럼 값을 원본으로 담는다. 키를 디스크·설정에 두지 않으므로 SIGKILL 로 sweep 전까지 남은
    // 파일은 읽을 수 없다. 스트림 암호(CTR)라 쓴 byte 수가 평문과 같아 디스크 상한의 뜻이 바뀌지 않는다.
    private SecretKey key;
    private boolean closed;
    // 열린 파일 핸들 — 다 읽지 않고 멈춘 iterator 도 닫을 때 같이 닫는다.
    private final Set<Closeable> streams = Collections.newSetFromMap(new IdentityHashMap<>());

    SpillScope(Path baseDir, long heapBudgetCells, long maxBytes) {
        this.baseDir = baseDir;
        this.heapBudgetCells = Math.max(0, heapBudgetCells);
        this.maxBytes = maxBytes;
    }

    /** @param maxBytes 0 이하면 디스크 상한 없음 */
    public static SpillScope onDisk(Path baseDir, long heapBudgetCells, long maxBytes) {
        return new SpillScope(baseDir, heapBudgetCells, maxBytes);
    }

    public List<Object[]> newRows() {
        return Spools.newRows(this);
    }

    /** 이 범위에서 쓴 디스크 byte — 지운 파일도 센다(상한은 한 채점이 쓴 총량이다). */
    public long bytesWritten() {
        return bytes;
    }

    boolean spillEnabled() {
        return baseDir != null;
    }

    /** 정렬 run 하나의 칸 수 — 예산의 1/4. */
    long runCells() {
        return Math.max(1, heapBudgetCells / 4);
    }

    boolean reserve(int cells) {
        if (baseDir == null) {
            return true;
        }
        if (heapCells + cells > heapBudgetCells) {
            return false;
        }
        heapCells += cells;
        return true;
    }

    void release(long cells) {
        if (baseDir == null) {
            return;
        }
        heapCells = Math.max(0, heapCells - cells);
    }

    void onBytes(long n) {
        bytes += n;
        // 닫는 중의 flush 는 지울 파일에 쓰는 것이라 상한을 묻지 않는다 — 여기서 던지면 디렉토리를 못 지운다.
        if (!closed && maxBytes > 0 && bytes > maxBytes) {
            throw SpillException.limitReached("채점 비교에 쓴 임시 디스크가 상한(" + readable(maxBytes)
                    + ")을 넘어 이 Eval Case 를 판정하지 못했습니다");
        }
    }

    private static String readable(long bytes) {
        DataSize size = DataSize.ofBytes(bytes);
        if (size.toGigabytes() > 0) return size.toGigabytes() + "GB";
        if (size.toMegabytes() > 0) return size.toMegabytes() + "MB";
        if (size.toKilobytes() > 0) return size.toKilobytes() + "KB";
        return bytes + "B";
    }

    SpillFile newFile() throws IOException {
        ensureOpen();
        if (baseDir == null) {
            throw new IllegalStateException("spill 경로가 없는 범위다");
        }
        if (dir == null) {
            key = newKey();
            Files.createDirectories(baseDir);
            dir = Files.createTempDirectory(baseDir, DIR_PREFIX);
        }
        byte[] iv = new byte[16];
        RANDOM.nextBytes(iv);
        return new SpillFile(dir.resolve("s" + (fileSeq++) + ".bin"), iv);
    }

    OutputStream openWrite(SpillFile file) throws IOException {
        return new CipherOutputStream(Files.newOutputStream(file.path()), cipher(Cipher.ENCRYPT_MODE, file));
    }

    InputStream openRead(SpillFile file) throws IOException {
        return new Decrypting(new BufferedInputStream(Files.newInputStream(file.path())),
                cipher(Cipher.DECRYPT_MODE, file));
    }

    private static SecretKey newKey() throws IOException {
        try {
            KeyGenerator generator = KeyGenerator.getInstance("AES");
            generator.init(256, RANDOM);
            return generator.generateKey();
        } catch (GeneralSecurityException e) {
            throw new IOException("채점 spill 키를 만들지 못했다: " + e.getMessage(), e);
        }
    }

    private Cipher cipher(int mode, SpillFile file) throws IOException {
        try {
            Cipher cipher = Cipher.getInstance(CIPHER);
            cipher.init(mode, key, new IvParameterSpec(file.iv()));
            return cipher;
        } catch (GeneralSecurityException e) {
            throw new IOException("채점 spill 암호를 열지 못했다: " + e.getMessage(), e);
        }
    }

    /** 범위 안 spill 파일 하나 — 쓰기와 읽기에 같은 iv 를 준다. */
    record SpillFile(Path path, byte[] iv) {
    }

    // CipherInputStream 이 아닌 까닭: 바닥 스트림의 EOF 를 한 번 보면 그 뒤에 쓰인 byte 를 읽지 않고, 512 byte 씩
    // 끊어 읽는다. 읽은 byte 를 그 자리에서 풀기만 해 cursor 가 평문 파일 스트림과 똑같이 굴게 한다.
    private static final class Decrypting extends FilterInputStream {
        private final Cipher cipher;

        Decrypting(InputStream in, Cipher cipher) {
            super(in);
            this.cipher = cipher;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = in.read(b, off, len);
            if (n > 0) {
                try {
                    if (cipher.update(b, off, n, b, off) != n) {
                        throw new IOException("채점 spill 복호화가 읽은 byte 와 어긋났다");
                    }
                } catch (ShortBufferException e) {
                    throw new IOException(e);
                }
            }
            return n;
        }

        // 건너뛴 byte 도 카운터를 돌려야 하므로 읽어서 버린다.
        @Override
        public long skip(long n) throws IOException {
            byte[] buf = new byte[(int) Math.min(n, 8192)];
            long left = n;
            while (left > 0) {
                int r = read(buf, 0, (int) Math.min(left, buf.length));
                if (r < 0) break;
                left -= r;
            }
            return n - left;
        }

        @Override
        public boolean markSupported() {
            return false;
        }
    }

    void track(Closeable stream) {
        streams.add(stream);
    }

    void untrack(Closeable stream) {
        streams.remove(stream);
    }

    int openStreams() {
        return streams.size();
    }

    void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("닫힌 채점 범위다");
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        for (Closeable c : streams) {
            try {
                c.close();
            } catch (IOException | RuntimeException ignored) {
                // 지울 파일의 핸들이다.
            }
        }
        streams.clear();
        key = null;
        if (dir != null) {
            try {
                FileSystemUtils.deleteRecursively(dir);
            } catch (IOException e) {
                log.warn("[eval] 채점 spill 디렉토리 삭제 실패 - {} ({}) — 다음 기동의 sweep 이 거둔다",
                        dir, e.getMessage());
            }
        }
    }
}
