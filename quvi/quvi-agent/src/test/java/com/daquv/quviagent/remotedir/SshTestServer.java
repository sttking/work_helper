package com.daquv.quviagent.remotedir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.PublicKey;
import java.util.AbstractMap.SimpleImmutableEntry;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.digest.BuiltinDigests;
import org.apache.sshd.common.file.nativefs.NativeFileSystemFactory;
import org.apache.sshd.common.session.Session;
import org.apache.sshd.common.signature.BuiltinSignatures;
import org.apache.sshd.common.util.net.SshdSocketAddress;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.auth.UserAuthFactory;
import org.apache.sshd.server.auth.keyboard.InteractiveChallenge;
import org.apache.sshd.server.auth.keyboard.KeyboardInteractiveAuthenticator;
import org.apache.sshd.server.auth.keyboard.UserAuthKeyboardInteractiveFactory;
import org.apache.sshd.server.auth.password.UserAuthPasswordFactory;
import org.apache.sshd.server.auth.pubkey.UserAuthPublicKeyFactory;
import org.apache.sshd.server.channel.ChannelSession;
import org.apache.sshd.server.command.AbstractCommandSupport;
import org.apache.sshd.server.command.Command;
import org.apache.sshd.server.forward.AcceptAllForwardingFilter;
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider;
import org.apache.sshd.server.session.ServerSession;
import org.apache.sshd.sftp.server.SftpSubsystem;
import org.apache.sshd.sftp.server.SftpSubsystemFactory;

/**
 * An SSH and SFTP server in the test's own process, on the loopback: a command runs under {@code /bin/sh -c}, except one that
 * names {@code sudo}, which asks a sudo-like password prompt on its terminal. A shell is a terminal that echoes what is typed and
 * knows a few words ({@link Terminal}). It counts the logins it was offered, so a test can
 * say none was.
 */
final class SshTestServer implements AutoCloseable {

    static final String USER = "user1";

    final SshServer sshd;
    final List<String> commands = new CopyOnWriteArrayList<>();
    final List<String> forwards = new CopyOnWriteArrayList<>();
    final AtomicInteger logins = new AtomicInteger();
    private volatile String sudoPassword = "sudo-pw";

    private SshTestServer(SshServer sshd) {
        this.sshd = sshd;
    }

    /** A server taking {@code password} for {@link #USER} by the password method only. */
    static SshTestServer password(String password) throws IOException {
        SshTestServer s = new SshTestServer(SshServer.setUpDefaultServer());
        s.sshd.setPasswordAuthenticator((user, pw, session) -> {
            s.logins.incrementAndGet();
            return USER.equals(user) && password.equals(pw);
        });
        return s.start(List.of(UserAuthPasswordFactory.INSTANCE));
    }

    /** A server asking {@code passwordPrompt}, unechoed, and {@code codePrompt} in one keyboard-interactive round. */
    static SshTestServer passwordAndCode(String passwordPrompt, String password, String codePrompt, boolean codeEcho, String code) throws IOException {
        SshTestServer s = new SshTestServer(SshServer.setUpDefaultServer());
        s.sshd.setKeyboardInteractiveAuthenticator(new KeyboardInteractiveAuthenticator() {
            @Override
            public InteractiveChallenge generateChallenge(ServerSession session, String username, String lang, String subMethods) {
                InteractiveChallenge c = new InteractiveChallenge();
                c.setInteractionInstruction("Two-step login");
                c.addPrompt(passwordPrompt, false);
                c.addPrompt(codePrompt, codeEcho);
                return c;
            }

            @Override
            public boolean authenticate(ServerSession session, String username, List<String> responses) {
                s.logins.incrementAndGet();
                return USER.equals(username) && responses.size() == 2 && password.equals(responses.get(0)) && code.equals(responses.get(1));
            }
        });
        return s.start(List.of(UserAuthKeyboardInteractiveFactory.INSTANCE));
    }

    /** A server asking only {@code codePrompt}, unechoed, by keyboard-interactive. */
    static SshTestServer code(String codePrompt, String code) throws IOException {
        SshTestServer s = new SshTestServer(SshServer.setUpDefaultServer());
        s.sshd.setKeyboardInteractiveAuthenticator(new KeyboardInteractiveAuthenticator() {
            @Override
            public InteractiveChallenge generateChallenge(ServerSession session, String username, String lang, String subMethods) {
                InteractiveChallenge c = new InteractiveChallenge();
                c.addPrompt(codePrompt, false);
                return c;
            }

            @Override
            public boolean authenticate(ServerSession session, String username, List<String> responses) {
                s.logins.incrementAndGet();
                return USER.equals(username) && List.of(code).equals(responses);
            }
        });
        return s.start(List.of(UserAuthKeyboardInteractiveFactory.INSTANCE));
    }

    /** A server taking only {@code key} for {@link #USER}. */
    static SshTestServer publicKey(PublicKey key) throws IOException {
        SshTestServer s = new SshTestServer(SshServer.setUpDefaultServer());
        s.sshd.setPublickeyAuthenticator((user, offered, session) -> {
            s.logins.incrementAndGet();
            return USER.equals(user) && KeyUtils.compareKeys(key, offered);
        });
        return s.start(List.of(UserAuthPublicKeyFactory.INSTANCE));
    }

    /** As {@link #publicKey}, but an old server: its one host key is RSA and it signs and verifies with {@code ssh-rsa} only. */
    static SshTestServer oldRsaOnly(PublicKey key) throws IOException {
        SshTestServer s = new SshTestServer(SshServer.setUpDefaultServer());
        s.sshd.setPublickeyAuthenticator((user, offered, session) -> USER.equals(user) && KeyUtils.compareKeys(key, offered));
        s.sshd.setSignatureFactories(List.of(BuiltinSignatures.rsa));
        return s.start(List.of(UserAuthPublicKeyFactory.INSTANCE), KeyUtils.RSA_ALGORITHM);
    }

    private SshTestServer start(List<UserAuthFactory> methods) throws IOException {
        return start(methods, KeyUtils.EC_ALGORITHM);
    }

    private SshTestServer start(List<UserAuthFactory> methods, String hostKey) throws IOException {
        sshd.setHost("127.0.0.1");
        sshd.setPort(0);
        SimpleGeneratorHostKeyProvider keys = new SimpleGeneratorHostKeyProvider();
        keys.setAlgorithm(hostKey);
        sshd.setKeyPairProvider(keys);
        sshd.setUserAuthFactories(methods);
        sshd.setFileSystemFactory(NativeFileSystemFactory.INSTANCE);
        sshd.setSubsystemFactories(List.of(new SftpSubsystemFactory() {
            @Override
            public Command createSubsystem(ChannelSession channel) throws IOException {
                return new SftpSubsystem(channel, this) {
                    // OpenSSH's sftp-server answers realpath(3) — symbolic links followed; this server's own only normalizes.
                    @Override
                    protected SimpleImmutableEntry<Path, Boolean> validateRealPath(int id, String path, Path f, LinkOption... options)
                            throws IOException {
                        Path normal = normalize(f);
                        return Files.exists(normal) ? new SimpleImmutableEntry<>(normal.toRealPath(), true)
                                : super.validateRealPath(id, path, f, options);
                    }
                };
            }
        }));
        sshd.setForwardingFilter(new AcceptAllForwardingFilter() {
            @Override
            protected boolean checkAcceptance(String request, Session session, SshdSocketAddress target) {
                forwards.add(target.getHostName() + ":" + target.getPort());
                return true;
            }
        });
        sshd.setCommandFactory((channel, command) -> new Run(command));
        sshd.setShellFactory(channel -> new Terminal());
        sshd.start();
        return this;
    }

    int port() {
        return sshd.getPort();
    }

    /** The host key's fingerprint, as OpenSSH prints it. */
    String fingerprint() throws Exception {
        PublicKey key = sshd.getKeyPairProvider().loadKeys(null).iterator().next().getPublic();
        return KeyUtils.getFingerPrint(BuiltinDigests.sha256, key);
    }

    void sudoPassword(String pw) {
        sudoPassword = pw;
    }

    @Override
    public void close() throws IOException {
        sshd.stop(true);
    }

    /**
     * A terminal: {@code size} prints its size now, {@code ask} reads a password without an echo, {@code flood} prints 24 MiB,
     * {@code exit} ends it; any other line is only echoed.
     */
    private static final class Terminal extends AbstractCommandSupport {
        Terminal() {
            super("shell", null);
        }

        @Override
        public void run() {
            try {
                say("$ ");
                for (String line = line(true); line != null && !line.equals("exit"); line = line(true)) {
                    switch (line) {
                        case "size" -> say(getEnvironment().getEnv().get("COLUMNS") + "x" + getEnvironment().getEnv().get("LINES") + "\r\n");
                        case "ask" -> {
                            say("Password: ");
                            line(false);
                            say("\r\nthanks\r\n");
                        }
                        case "flood" -> {
                            String row = "0123456789abcde\n".repeat(4096);
                            for (int i = 0; i < 384; i++) {
                                say(row);
                            }
                            say("flooded\r\n");
                        }
                        default -> {
                        }
                    }
                    say("$ ");
                }
                onExit(0);
            } catch (IOException e) {
                onExit(255, e.getMessage());
            }
        }

        private void say(String text) throws IOException {
            getOutputStream().write(text.getBytes(StandardCharsets.UTF_8));
            getOutputStream().flush();
        }

        private String line(boolean echo) throws IOException {
            ByteArrayOutputStream line = new ByteArrayOutputStream();
            for (int b; (b = getInputStream().read()) >= 0; ) {
                if (b == '\r') {
                    if (echo) {
                        say("\r\n");
                    }
                    return line.toString(StandardCharsets.UTF_8);
                }
                line.write(b);
                if (echo) {
                    getOutputStream().write(b);
                    getOutputStream().flush();
                }
            }
            return null;
        }
    }

    private final class Run extends AbstractCommandSupport {
        Run(String command) {
            super(command, null);
        }

        @Override
        public void run() {
            commands.add(getCommand());
            try {
                if (getCommand().contains("sudo")) {
                    sudo();
                } else {
                    shell();
                }
            } catch (IOException | InterruptedException e) {
                onExit(255, e.getMessage());
            }
        }

        // sudo's own prompt, its answer read from the terminal; the password it got is printed back, as a careless script might.
        private void sudo() throws IOException {
            OutputStream out = getOutputStream();
            for (int attempt = 0; attempt < 2; attempt++) {
                out.write("[sudo] password for user1: ".getBytes(StandardCharsets.UTF_8));
                out.flush();
                String line = readLine(getInputStream());
                if (line == null) {
                    out.write("sudo: a terminal is required to read the password\n".getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    onExit(1);
                    return;
                }
                if (line.equals(sudoPassword)) {
                    out.write(("root\r\ntyped " + line + "\r\n").getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    onExit(0);
                    return;
                }
                out.write("Sorry, try again.\r\n".getBytes(StandardCharsets.UTF_8));
            }
            onExit(1);
        }

        private void shell() throws IOException, InterruptedException {
            Process p = new ProcessBuilder("/bin/sh", "-c", getCommand()).start();
            Thread in = new Thread(() -> pump(getInputStream(), p.getOutputStream(), true));
            Thread err = new Thread(() -> pump(p.getErrorStream(), getErrorStream(), false));
            in.start();
            err.start();
            pump(p.getInputStream(), getOutputStream(), false);
            err.join();
            int code = p.waitFor();
            onExit(code);
        }

        private void pump(InputStream from, OutputStream to, boolean closeAfter) {
            try {
                byte[] buf = new byte[8192];
                for (int n; (n = from.read(buf)) >= 0; ) {
                    to.write(buf, 0, n);
                    to.flush();
                }
            } catch (IOException e) {
                // The other end went.
            } finally {
                if (closeAfter) {
                    try {
                        to.close();
                    } catch (IOException e) {
                        // Already closed.
                    }
                }
            }
        }

        private String readLine(InputStream in) throws IOException {
            ByteArrayOutputStream line = new ByteArrayOutputStream();
            for (int b; (b = in.read()) >= 0; ) {
                if (b == '\n' || b == '\r') {
                    return line.toString(StandardCharsets.UTF_8);
                }
                line.write(b);
            }
            return null;
        }
    }
}
