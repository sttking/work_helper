package com.daquv.quviagent.remotedir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Random;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.nativeapp.AppLink;
import com.daquv.quviagent.pccall.ShipSends;
import com.daquv.quviagent.remotedir.DomainHostKeys.Role;

/**
 * boundary — a package's upload on a kept account's session, against a real SFTP server: it lands in the target directory as the
 * target resolves it, a cut upload is taken up from the guard's distance behind its end only after the part before that hashes the
 * same on the target — a part that differs, or one too short to trust, starts over from 0 — and the finished file is checked by its
 * size and its sha256 there, so a file that is not the package never ends checked.
 *
 * Rule: RD-I34
 */
class KeptShipUploadTest {

    private static final String PASSWORD = "kept-pw";
    // The production guard is 8 MiB; the test keeps the same arithmetic over a smaller window.
    private static final long GUARD = 64 * 1024;
    private static final int CHUNK = 4 * 1024;

    @TempDir
    Path tmp;

    private SshTestServer server;
    private Path pkg;
    private byte[] bytes;
    private String sha256;
    private final List<String> stages = new ArrayList<>();
    private final KeptShipUpload.Progress progress = new KeptShipUpload.Progress() {
        @Override
        public void uploading(long resumedFrom) {
            stages.add("UPLOADING " + resumedFrom);
        }

        @Override
        public void sent(long bytes) {
        }

        @Override
        public void verifying() {
            stages.add("VERIFYING");
        }
    };

    @BeforeEach
    void setUp() throws Exception {
        server = SshTestServer.password(PASSWORD);
        bytes = new byte[300 * 1024 + 123];
        new Random(7).nextBytes(bytes);
        pkg = Files.write(tmp.resolve("release.tar"), bytes);
        sha256 = HexFormat.of().formatHex(ShipSends.sha256().digest(bytes));
    }

    @AfterEach
    void tearDown() throws IOException {
        server.close();
    }

    private KeptSsh.Connection connect(Path dir) throws IOException {
        KeptSsh.Endpoints at = new KeptSsh.Endpoints(new KeptSsh.Endpoint("127.0.0.1", server.port()), null, dir.toString());
        KeptAccounts.Opened account = new KeptAccounts.Opened(new KeptAccounts.Secret(SshTestServer.USER, PASSWORD, null, null), null, null);
        return KeptSsh.connect(at, account, new KeptSsh.Deps() {
            @Override
            public KeptSsh.Pipe open(String host, int port) throws IOException {
                Socket s = new Socket(host, port);
                return new KeptSsh.Pipe() {
                    @Override
                    public InputStream in() {
                        try {
                            return s.getInputStream();
                        } catch (IOException e) {
                            throw new IllegalStateException(e);
                        }
                    }

                    @Override
                    public OutputStream out() {
                        try {
                            return s.getOutputStream();
                        } catch (IOException e) {
                            throw new IllegalStateException(e);
                        }
                    }

                    @Override
                    public void close() throws IOException {
                        s.close();
                    }
                };
            }

            @Override
            public boolean hostKey(Role role, KeptSsh.Endpoint endpoint, String fingerprint) {
                return true;
            }

            @Override
            public Optional<List<String>> prompt(Role role, String title, List<AppLink.Prompt> prompts) {
                return Optional.empty();
            }
        });
    }

    private KeptShipUpload.Uploaded upload(Path dir, String declaredSha, long declaredSize) throws Exception {
        try (KeptSsh.Connection conn = connect(dir)) {
            return KeptShipUpload.upload(conn, pkg, dir.toString(), "release.tar", declaredSize, declaredSha, progress, GUARD, CHUNK);
        }
    }

    @Test
    void thePackageLandsInTheTargetDirectory_madeWhenMissing_andIsCheckedThereBySizeAndSha256() throws Exception {
        Path dir = tmp.resolve("srv/deep/release");

        KeptShipUpload.Uploaded up = upload(dir, sha256, bytes.length);

        assertThat(up.remote()).isEqualTo(dir.toRealPath().resolve("release.tar").toString());
        assertThat(up.resumedFrom()).isZero();
        assertThat(up.remoteVerified()).isTrue();
        assertThat(Files.readAllBytes(dir.resolve("release.tar"))).isEqualTo(bytes);
        assertThat(stages).containsExactly("UPLOADING 0", "VERIFYING");
        assertThat(server.commands).containsExactly("sha256sum -- '" + up.remote() + "'");
    }

    @Test
    void aCutUploadIsTakenUpBehindItsEndFromACheckedPart() throws Exception {
        Path dir = Files.createDirectories(tmp.resolve("srv"));
        int cut = 200 * 1024 + 77;
        // What a cut upload left: the first part whole, and a tail of writes that never landed right.
        byte[] left = Arrays.copyOf(bytes, cut);
        Arrays.fill(left, cut - 1000, cut, (byte) 0);
        Files.write(dir.resolve("release.tar"), left);

        KeptShipUpload.Uploaded up = upload(dir, sha256, bytes.length);

        long expected = (cut - GUARD) / CHUNK * CHUNK;
        assertThat(up.resumedFrom()).isEqualTo(expected).isPositive();
        assertThat(up.remoteVerified()).isTrue();
        assertThat(Files.readAllBytes(dir.resolve("release.tar"))).isEqualTo(bytes);
        assertThat(stages).containsExactly("UPLOADING " + expected, "VERIFYING");
        assertThat(server.commands.get(0)).isEqualTo("head -c " + expected + " -- '" + up.remote() + "' | sha256sum");
    }

    @Test
    void aPartThatDiffersBeforeTheResumePointIsNotTrusted_andTheUploadStartsOver() throws Exception {
        Path dir = Files.createDirectories(tmp.resolve("srv"));
        byte[] left = Arrays.copyOf(bytes, 200 * 1024);
        left[10] ^= 1;
        Files.write(dir.resolve("release.tar"), left);

        KeptShipUpload.Uploaded up = upload(dir, sha256, bytes.length);

        assertThat(up.resumedFrom()).isZero();
        assertThat(Files.readAllBytes(dir.resolve("release.tar"))).isEqualTo(bytes);
    }

    @Test
    void aPartNoLongerThanTheGuardOrLongerThanThePackageStartsOver() throws Exception {
        assertThat(KeptShipUpload.resumePoint(null, 1000, 100, 10)).isZero();
        assertThat(KeptShipUpload.resumePoint(100L, 1000, 100, 10)).isZero();
        assertThat(KeptShipUpload.resumePoint(1001L, 1000, 100, 10)).isZero();
        assertThat(KeptShipUpload.resumePoint(355L, 1000, 100, 10)).isEqualTo(250);
        assertThat(KeptShipUpload.resumePoint(1000L, 1000, 100, 10)).isEqualTo(900);

        Path dir = Files.createDirectories(tmp.resolve("srv"));
        byte[] longer = Arrays.copyOf(bytes, bytes.length + 5000);
        Files.write(dir.resolve("release.tar"), longer);
        KeptShipUpload.Uploaded up = upload(dir, sha256, bytes.length);
        assertThat(up.resumedFrom()).isZero();
        assertThat(Files.readAllBytes(dir.resolve("release.tar"))).as("truncated, not kept longer").isEqualTo(bytes);
    }

    @Test
    void aFileThatIsNotThePackageOnTheTargetFailsTheEndCheck_neverEndingChecked() throws Exception {
        Path dir = Files.createDirectories(tmp.resolve("srv"));

        assertThatThrownBy(() -> upload(dir, "0".repeat(64), bytes.length)).hasMessageContaining("원격 파일 해시가 달라요");
        assertThatThrownBy(() -> upload(dir, sha256, bytes.length + 1L)).hasMessageContaining("원격 파일 크기가 달라요");
    }
}
