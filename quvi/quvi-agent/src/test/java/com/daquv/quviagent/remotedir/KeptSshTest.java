package com.daquv.quviagent.remotedir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.PublicKey;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import org.apache.sshd.common.config.keys.AuthorizedKeyEntry;
import org.apache.sshd.common.config.keys.PublicKeyEntryResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.daquv.quviagent.contract.PcCallApi;
import com.daquv.quviagent.nativeapp.AppLink;
import com.daquv.quviagent.pccall.PcCalls;
import com.daquv.quviagent.remotedir.DomainHostKeys.Role;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.KeyPair;

/**
 * boundary — quring's own SSH session with a kept account, against a real SSH and SFTP server: the host key is decided before any
 * secret is sent, a password question is answered with the kept password, once per login, while any other login question goes to the person, a
 * private key logs in with its passphrase, a jump host's leg carries the target's inside it, sudo's own prompt is answered once
 * with the kept sudo password and the password never shows in the output, and a remote server's command and files keep to the
 * directory with the same outcome the app gives.
 *
 * Rule: RD-I31, RD-I11, RD-I24
 */
class KeptSshTest {

    private static final String PASSWORD = "kept-pw";

    @TempDir
    Path tmp;

    private final List<SshTestServer> servers = new CopyOnWriteArrayList<>();
    private final List<String> opened = new CopyOnWriteArrayList<>();
    private final List<String> asked = new CopyOnWriteArrayList<>();

    @AfterEach
    void stop() throws IOException {
        for (SshTestServer s : servers) {
            s.close();
        }
    }

    private SshTestServer serve(SshTestServer s) {
        servers.add(s);
        return s;
    }

    /** The deps a session runs on: plain TCP from this process, the host keys and the questions as the test says. */
    private KeptSsh.Deps deps(Function<String, Boolean> hostKey, Function<List<AppLink.Prompt>, Optional<List<String>>> answer) {
        return new KeptSsh.Deps() {
            @Override
            public KeptSsh.Pipe open(String host, int port) throws IOException {
                opened.add(host + ":" + port);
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
            public boolean hostKey(Role role, KeptSsh.Endpoint at, String fingerprint) {
                asked.add(role + " " + at + " " + fingerprint);
                return hostKey.apply(fingerprint);
            }

            @Override
            public Optional<List<String>> prompt(Role role, String title, List<AppLink.Prompt> prompts) {
                prompts.forEach(p -> asked.add("prompt " + role + " " + title + " " + p.text() + " echo=" + p.echo()));
                return answer.apply(prompts);
            }
        };
    }

    private static KeptAccounts.Opened password(String sudo) {
        return new KeptAccounts.Opened(new KeptAccounts.Secret(SshTestServer.USER, PASSWORD, null, null), null, sudo);
    }

    private static KeptSsh.Endpoints at(SshTestServer target, SshTestServer jump, Path dir) {
        return new KeptSsh.Endpoints(new KeptSsh.Endpoint("127.0.0.1", target.port()),
                jump == null ? null : new KeptSsh.Endpoint("127.0.0.1", jump.port()), dir.toString());
    }

    private static ObjectNode exec(Path dir, String command) {
        return JsonMappers.DEFAULT.createObjectNode().put("command", command).put("dir", dir.toString()).put("alias", "web1");
    }

    @Test
    void aCommandRunsInTheDirectoryWithItsOwnStreamsAndExitStatusAndItsStdinEndsAtOnce() throws Exception {
        SshTestServer server = serve(SshTestServer.password(PASSWORD));
        Path dir = Files.createDirectory(tmp.resolve("srv"));

        try (KeptSsh.Connection conn = KeptSsh.connect(at(server, null, dir), password(null), deps(fp -> true, p -> Optional.empty()))) {
            PcCallApi.Result r = KeptRemoteRun.run(conn, PcCalls.REMOTE_EXEC, exec(dir, "pwd; echo warn >&2; cat; exit 3"), () -> null);

            assertThat(r.ok()).isFalse();
            assertThat(r.exitCode()).isEqualTo(3);
            assertThat(r.stdout()).isEqualTo(dir.toRealPath() + "\n");
            assertThat(r.stderr()).isEqualTo("warn\n");
            assertThat(r.error()).isNull();
        }
        assertThat(server.commands).containsExactly("cd -- '" + dir + "' || exit\npwd; echo warn >&2; cat; exit 3");
    }

    @Test
    void anOutputLongerThanTheCaptureKeepsItsHeadAndTailWithTheCutMarkedAsTheAppMarksIt() throws Exception {
        SshTestServer server = serve(SshTestServer.password(PASSWORD));

        try (KeptSsh.Connection conn = KeptSsh.connect(at(server, null, tmp), password(null), deps(fp -> true, p -> Optional.empty()))) {
            KeptSsh.ExecOutcome r = KeptSsh.exec(conn.target(), "head -c 20000 /dev/zero | tr '\\0' a");

            assertThat(r.stdout()).startsWith("a".repeat(8192) + "\n…[" + (20000 - 16384) + " bytes cut]…\n").endsWith("a".repeat(8192));
            assertThat(r.exitCode()).isZero();
        }
    }

    @Test
    void theHostKeyIsDecidedBeforeAnySecretIsSent() throws Exception {
        SshTestServer server = serve(SshTestServer.password(PASSWORD));

        assertThatThrownBy(() -> KeptSsh.connect(at(server, null, tmp), password(null), deps(fp -> false, p -> Optional.empty())))
                .isInstanceOf(KeptSsh.ConnectFailed.class)
                .hasMessage("127.0.0.1:" + server.port() + "의 호스트 키(" + server.fingerprint() + ")가 고정된 키가 아니거나 확인받지 못해 접속하지 않았어요");
        assertThat(asked).containsExactly("TARGET 127.0.0.1:" + server.port() + " " + server.fingerprint());
        assertThat(server.logins).as("no login was tried").hasValue(0);
    }

    @Test
    void aPasswordQuestionIsAnsweredWithTheKeptPasswordAndOnlyTheOtherQuestionGoesToThePerson() throws Exception {
        SshTestServer server = serve(SshTestServer.passwordAndCode("Password: ", PASSWORD, "Verification code: ", true, "123456"));

        try (KeptSsh.Connection conn = KeptSsh.connect(at(server, null, tmp), password(null),
                deps(fp -> true, p -> Optional.of(List.of("123456"))))) {
            assertThat(KeptSsh.exec(conn.target(), "echo in").stdout()).isEqualTo("in\n");
        }
        assertThat(asked).contains("prompt TARGET Two-step login Verification code:  echo=true")
                .noneMatch(a -> a.contains("Password"));

        asked.clear();
        assertThatThrownBy(() -> KeptSsh.connect(at(server, null, tmp), password(null), deps(fp -> true, p -> Optional.empty())))
                .isInstanceOf(KeptSsh.ConnectFailed.class).hasMessage("로그인 질문에 답하지 않아 접속하지 않았어요.");
    }

    @ParameterizedTest
    @CsvSource({"Password:, Passcode:", "user1@web1's password:, One-time password:", "Enter passphrase:, Enter PASSCODE:",
            "Pass:, Pass code:", "Passwd:, OTP password for user1:", "user1의 암호:, 일회용 비밀번호:", "비밀번호:, OTP 비밀번호:"})
    void anUnechoedOneTimeQuestionGoesToThePersonThoughItNamesAPassword(String passwordPrompt, String codePrompt) throws Exception {
        SshTestServer server = serve(SshTestServer.passwordAndCode(passwordPrompt, PASSWORD, codePrompt, false, "123456"));

        try (KeptSsh.Connection conn = KeptSsh.connect(at(server, null, tmp), password(null),
                deps(fp -> true, p -> Optional.of(List.of("123456"))))) {
            assertThat(KeptSsh.exec(conn.target(), "echo in").stdout()).isEqualTo("in\n");
        }
        assertThat(asked).filteredOn(a -> a.startsWith("prompt "))
                .containsExactly("prompt TARGET Two-step login " + codePrompt + " echo=false");
    }

    @Test
    void aKeptPasswordTheServerRefusesIsSentOnceAndTheLoginEndsSayingSo() throws Exception {
        for (SshTestServer server : List.of(serve(SshTestServer.password("changed-pw")),
                serve(SshTestServer.passwordAndCode("Password: ", "changed-pw", "Verification code: ", true, "123456")))) {
            assertThatThrownBy(() -> KeptSsh.connect(at(server, null, tmp), password(null),
                    deps(fp -> true, p -> Optional.of(List.of("123456")))))
                    .isInstanceOf(KeptSsh.ConnectFailed.class)
                    .hasMessageStartingWith("127.0.0.1:" + server.port() + "이(가) 비밀번호를 다시 물어 로그인을 끝냈어요");
            assertThat(server.logins).hasValue(1);
        }
    }

    @Test
    void aMistypedOneTimeCodeIsAskedOfThePersonAgain() throws Exception {
        SshTestServer server = serve(SshTestServer.code("Verification code: ", "123456"));

        try (KeptSsh.Connection conn = KeptSsh.connect(at(server, null, tmp), password(null),
                deps(fp -> true, p -> Optional.of(List.of(server.logins.get() == 0 ? "000000" : "123456"))))) {
            assertThat(KeptSsh.exec(conn.target(), "echo in").stdout()).isEqualTo("in\n");
        }
        assertThat(server.logins).hasValue(2);
    }

    @Test
    void aPrivateKeyLogsInWithItsPassphrase() throws Exception {
        KeyPair pair = KeyPair.genKeyPair(new JSch(), KeyPair.RSA, 2048);
        ByteArrayOutputStream privateKey = new ByteArrayOutputStream();
        pair.writePrivateKey(privateKey, "phrase".getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        pair.writePublicKey(line, "kept");
        PublicKey publicKey = AuthorizedKeyEntry.parseAuthorizedKeyEntry(line.toString(StandardCharsets.UTF_8).strip())
                .resolvePublicKey(null, PublicKeyEntryResolver.IGNORING);
        SshTestServer server = serve(SshTestServer.publicKey(publicKey));
        String key = privateKey.toString(StandardCharsets.UTF_8);
        assertThat(KeptAccounts.opens(key, "phrase")).isTrue();
        assertThat(KeptAccounts.opens(key, "wrong")).isFalse();
        assertThat(KeptAccounts.opens("not a key", null)).isFalse();

        KeptAccounts.Opened account = new KeptAccounts.Opened(new KeptAccounts.Secret(SshTestServer.USER, null, key, "phrase"), null, null);
        try (KeptSsh.Connection conn = KeptSsh.connect(at(server, null, tmp), account, deps(fp -> true, p -> Optional.empty()))) {
            assertThat(KeptSsh.exec(conn.target(), "echo key").stdout()).isEqualTo("key\n");
        }
    }

    @Test
    void anOldServerThatSignsWithSshRsaOnlyIsStillLoggedInTo() throws Exception {
        KeyPair pair = KeyPair.genKeyPair(new JSch(), KeyPair.RSA, 2048);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        pair.writePrivateKey(out);
        SshTestServer server = serve(SshTestServer.oldRsaOnly(AuthorizedKeyEntry.parseAuthorizedKeyEntry(
                "ssh-rsa " + Base64.getEncoder().encodeToString(pair.getPublicKeyBlob())).resolvePublicKey(null, PublicKeyEntryResolver.IGNORING)));
        KeptAccounts.Opened account = new KeptAccounts.Opened(new KeptAccounts.Secret(SshTestServer.USER, null,
                out.toString(StandardCharsets.US_ASCII), null), null, null);

        try (KeptSsh.Connection conn = KeptSsh.connect(at(server, null, tmp), account, deps(fp -> true, p -> Optional.empty()))) {
            assertThat(KeptSsh.exec(conn.target(), "echo old").stdout()).isEqualTo("old\n");
        }
        assertThat(asked).containsExactly("TARGET 127.0.0.1:" + server.port() + " " + server.fingerprint());
    }

    @Test
    void throughTheJumpHostOnlyTheJumpHostIsOpenedAndTheTargetsLegRidesInsideIt() throws Exception {
        SshTestServer jump = serve(SshTestServer.password("jump-pw"));
        SshTestServer target = serve(SshTestServer.password(PASSWORD));
        KeptAccounts.Opened account = new KeptAccounts.Opened(new KeptAccounts.Secret(SshTestServer.USER, PASSWORD, null, null),
                new KeptAccounts.Secret(SshTestServer.USER, "jump-pw", null, null), null);

        try (KeptSsh.Connection conn = KeptSsh.connect(at(target, jump, tmp), account, deps(fp -> true, p -> Optional.empty()))) {
            assertThat(KeptSsh.exec(conn.target(), "echo target").stdout()).isEqualTo("target\n");
        }
        assertThat(opened).containsExactly("127.0.0.1:" + jump.port());
        assertThat(jump.forwards).containsExactly("127.0.0.1:" + target.port());
        assertThat(asked).containsExactly("JUMP 127.0.0.1:" + jump.port() + " " + jump.fingerprint(),
                "TARGET 127.0.0.1:" + target.port() + " " + target.fingerprint());
        assertThat(target.commands).containsExactly("echo target");
        assertThat(jump.commands).isEmpty();

        assertThatThrownBy(() -> KeptSsh.connect(at(target, jump, tmp), password(null), deps(fp -> true, p -> Optional.empty())))
                .isInstanceOf(KeptSsh.ConnectFailed.class).hasMessageContaining("no jump account");
    }

    @Test
    void sudosOwnPromptIsAnsweredOnceWithTheKeptSudoPasswordWhichNeverShows() throws Exception {
        SshTestServer server = serve(SshTestServer.password(PASSWORD));

        try (KeptSsh.Connection conn = KeptSsh.connect(at(server, null, tmp), password("sudo-pw"), deps(fp -> true, p -> Optional.empty()))) {
            KeptSsh.ExecOutcome ok = KeptSsh.execCommand(conn, "sudo whoami", true);
            assertThat(ok.exitCode()).isZero();
            assertThat(ok.stdout()).isEqualTo("[sudo] password for user1: root\ntyped ••••\n").doesNotContain("sudo-pw");

            server.sudoPassword("another");
            KeptSsh.ExecOutcome again = KeptSsh.execCommand(conn, "sudo whoami", true);
            assertThat(again.exitCode()).isNull();
            assertThat(again.stderr()).isEqualTo(KeptSsh.sudoAskedAgain());
        }
        try (KeptSsh.Connection conn = KeptSsh.connect(at(server, null, tmp), password(null), deps(fp -> true, p -> Optional.empty()))) {
            KeptSsh.ExecOutcome none = KeptSsh.execCommand(conn, "sudo whoami", true);
            assertThat(none.stdout()).as("without a kept sudo password nothing is answered").contains("a terminal is required");
            assertThat(none.exitCode()).isEqualTo(1);
        }
    }

    @Test
    void aCommandAskedAboutAsSudoRunsOnATerminalHoweverSudoIsWritten() throws Exception {
        SshTestServer server = serve(SshTestServer.password(PASSWORD));

        try (KeptSsh.Connection conn = KeptSsh.connect(at(server, null, tmp), password("sudo-pw"), deps(fp -> true, p -> Optional.empty()))) {
            for (String command : List.of("sudo whoami", "/usr/bin/sudo whoami", "bash -c 'sudo whoami'", "bash -c \"/usr/bin/sudo whoami\"")) {
                PcCallApi.Result r = KeptRemoteRun.run(conn, PcCalls.REMOTE_EXEC, exec(tmp, command), () -> null);
                assertThat(r.exitCode()).as(command).isZero();
                assertThat(r.stdout()).as(command).isEqualTo("[sudo] password for user1: root\ntyped ••••\n");
            }
        }
    }

    @Test
    void filesArePulledAndPushedOnlyInsideTheDirectoryAsTheHostResolvesIt() throws Exception {
        SshTestServer server = serve(SshTestServer.password(PASSWORD));
        Path dir = Files.createDirectory(tmp.resolve("srv")).toRealPath();
        Path outside = Files.writeString(tmp.resolve("secret.txt"), "outside");
        Files.writeString(dir.resolve("app.log"), "line one\n");
        Files.createSymbolicLink(dir.resolve("escape"), outside);
        byte[] bytes = "pushed bytes".getBytes(StandardCharsets.UTF_8);

        try (KeptSsh.Connection conn = KeptSsh.connect(at(server, null, dir), password(null), deps(fp -> true, p -> Optional.empty()))) {
            PcCallApi.Result pulled = KeptRemoteRun.run(conn, PcCalls.REMOTE_PULL, file(dir, dir + "/app.log", null), () -> null);
            assertThat(pulled.ok()).isTrue();
            assertThat(Base64.getDecoder().decode(pulled.contentBase64())).isEqualTo("line one\n".getBytes(StandardCharsets.UTF_8));

            PcCallApi.Result escaped = KeptRemoteRun.run(conn, PcCalls.REMOTE_PULL, file(dir, dir + "/escape", null), () -> null);
            assertThat(escaped.ok()).isFalse();
            assertThat(escaped.error()).isEqualTo(dir + "/escape (" + outside.toRealPath() + ")은(는) 시작 디렉토리 " + dir + " 밖이라 하지 않아요.");
            assertThat(escaped.contentBase64()).isNull();

            PcCallApi.Result pushed = KeptRemoteRun.run(conn, PcCalls.REMOTE_PUSH, file(dir, dir + "/up*load.txt", bytes.length), () -> bytes);
            assertThat(pushed.ok()).as(pushed.error()).isTrue();
            assertThat(pushed.stdout()).isEqualTo(dir + "/up*load.txt에 " + bytes.length + " bytes를 썼어요.");
            assertThat(Files.readAllBytes(dir.resolve("up*load.txt"))).isEqualTo(bytes);

            PcCallApi.Result viaLink = KeptRemoteRun.run(conn, PcCalls.REMOTE_PUSH, file(dir, dir + "/escape", bytes.length), () -> bytes);
            assertThat(viaLink.ok()).isFalse();
            assertThat(viaLink.error()).contains("밖이라 하지 않아요");
            assertThat(Files.readString(outside)).isEqualTo("outside");

            PcCallApi.Result wrongSize = KeptRemoteRun.run(conn, PcCalls.REMOTE_PUSH, file(dir, dir + "/b.txt", 3), () -> bytes);
            assertThat(wrongSize.error()).isEqualTo("서버가 보낸 내용이 " + bytes.length + " bytes로, 요청의 크기(3 bytes)와 달라 쓰지 않아요.");
            assertThat(dir.resolve("b.txt")).doesNotExist();

            ObjectNode slots = exec(dir, "echo $API_KEY");
            slots.putArray("secrets").add("API_KEY");
            assertThatThrownBy(() -> KeptRemoteRun.run(conn, PcCalls.REMOTE_EXEC, slots, () -> null))
                    .isInstanceOf(KeptRemoteRun.Refused.class).hasMessage(KeptRemoteRun.secretHere());
        }
        assertThat(server.commands).as("a slot's command never reached the server").isEmpty();
    }

    private static ObjectNode file(Path dir, String path, Integer size) {
        ObjectNode n = JsonMappers.DEFAULT.createObjectNode().put("path", path).put("dir", dir.toString());
        if (size != null) {
            n.put("size", size);
        }
        return n.put("alias", "web1");
    }
}
