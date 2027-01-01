package com.daquv.quviagent.remotedir;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;

import com.daquv.quviagent.nativeapp.AppLink;
import com.daquv.quviagent.remotedir.DomainHostKeys.Role;
import com.daquv.quviagent.words.Words;
import com.jcraft.jsch.Channel;
import com.jcraft.jsch.ChannelExec;
import com.jcraft.jsch.HostKey;
import com.jcraft.jsch.HostKeyRepository;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Proxy;
import com.jcraft.jsch.Session;
import com.jcraft.jsch.SocketFactory;
import com.jcraft.jsch.UIKeyboardInteractive;
import com.jcraft.jsch.UserInfo;

/**
 * An SSH session in quring with a kept account (RD-I31), over bytes the person's app relays: the first leg runs on a connection the
 * app opened to the jump host (or the target when there is none); with a jump host the second leg is a {@code direct-tcpip} channel
 * inside the first, so both legs' bytes pass the same app and the app sees only the encrypted first leg.
 *
 * <p>Trap: the host key decides before any secret is sent — JSch asks {@link Deps#hostKey} during the key exchange, before
 * authentication, and a refused key ends the connect there. Nothing here waits on a clock: the first connect waits for the person to
 * confirm the host key, a login for their OTP, each bounded by the link's own wait.
 */
final class KeptSsh {

    /** One address of a domain. */
    record Endpoint(String host, int port) {
        @Override
        public String toString() {
            return host + ":" + port;
        }
    }

    /** What a domain's session may reach: its target, and its one customer-side jump host ({@code null} without one). */
    record Endpoints(Endpoint target, Endpoint jump, String dir) {
    }

    /** A connection's bytes; closing it ends the connection. */
    interface Pipe extends Closeable {
        InputStream in();

        OutputStream out();
    }

    /** What a connect needs from around it — the relay, the host-key decision and the person's answers. */
    interface Deps {
        Pipe open(String host, int port) throws IOException;

        /** Whether this key may be used: the pinned one, or a first one the person confirmed (and that was pinned). */
        boolean hostKey(Role role, Endpoint at, String fingerprint) throws IOException, InterruptedException;

        /** The person's answers to the server's questions (an OTP) — empty for a cancel. */
        Optional<List<String>> prompt(Role role, String title, List<AppLink.Prompt> prompts) throws IOException, InterruptedException;
    }

    /** Why a connect failed, in words the person and the conversation can read (never a secret). */
    static final class ConnectFailed extends IOException {
        ConnectFailed(String message) {
            super(message);
        }
    }

    /** An open session on the target, and a close that ends every leg. */
    static final class Connection implements AutoCloseable {
        private final List<Session> legs;
        private final List<Pipe> pipes;
        private final CompletableFuture<Void> ended = new CompletableFuture<>();
        /** What sudo is answered with — null: not answered. */
        final String sudoPassword;

        private Connection(List<Session> legs, List<Pipe> pipes, String sudoPassword) {
            this.legs = legs;
            this.pipes = pipes;
            this.sudoPassword = sudoPassword;
        }

        Session target() {
            return legs.get(legs.size() - 1);
        }

        /** Runs {@code then} once a leg's bytes ended, whoever ended them — at once when they have. */
        void whenEnded(Runnable then) {
            ended.thenRun(then);
        }

        // JSch tells nobody that a session dropped; it closes the bytes it ran on.
        private Pipe watched(Pipe pipe) {
            return new Pipe() {
                @Override
                public InputStream in() {
                    return pipe.in();
                }

                @Override
                public OutputStream out() {
                    return pipe.out();
                }

                @Override
                public void close() throws IOException {
                    try {
                        pipe.close();
                    } finally {
                        ended.complete(null);
                    }
                }
            };
        }

        @Override
        public void close() {
            List<Session> reversed = new ArrayList<>(legs);
            Collections.reverse(reversed);
            reversed.forEach(Session::disconnect);
            pipes.forEach(KeptSsh::quietly);
        }
    }

    // A prompt the server answers itself with the kept password — the person never sees nor types the shared secret.
    private static final Pattern PASSWORD_PROMPT = Pattern.compile(
            "pass(word|phrase|wd|\\b(?![ -]?code))|암호|비밀번호", Pattern.CASE_INSENSITIVE);
    // A one-time password's question names a password too, but only the person has the answer.
    private static final Pattern ONE_TIME_PROMPT = Pattern.compile("one[ -]?time|otp|token|dynamic|일회용|1회용", Pattern.CASE_INSENSITIVE);

    private KeptSsh() {
    }

    private static boolean asksKeptPassword(String prompt) {
        return PASSWORD_PROMPT.matcher(prompt).find() && !ONE_TIME_PROMPT.matcher(prompt).find();
    }

    static Connection connect(Endpoints e, KeptAccounts.Opened account, Deps deps) throws ConnectFailed {
        if (e.jump() != null && account.jump() == null) {
            throw new ConnectFailed("the domain has a jump host but no jump account is kept");
        }
        List<Session> legs = new ArrayList<>();
        List<Pipe> pipes = new ArrayList<>();
        Connection conn = new Connection(legs, pipes, account.sudo());
        try {
            Endpoint first = e.jump() != null ? e.jump() : e.target();
            Pipe sock = conn.watched(deps.open(first.host(), first.port()));
            pipes.add(sock);
            legs.add(leg(sock, first, e.jump() != null ? Role.JUMP : Role.TARGET, e.jump() != null ? account.jump() : account.target(), deps));
            if (e.jump() == null) {
                return conn;
            }
            Pipe inner = conn.watched(forward(legs.get(0), e.target()));
            legs.add(leg(inner, e.target(), Role.TARGET, account.target(), deps));
            return conn;
        } catch (ConnectFailed failed) {
            conn.close();
            throw failed;
        } catch (IOException | InterruptedException | RuntimeException failed) {
            conn.close();
            if (failed instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new ConnectFailed(failed.getMessage() == null ? failed.getClass().getSimpleName() : failed.getMessage());
        }
    }

    // A channel from the jump host to the target, as the next leg's bytes.
    private static Pipe forward(Session jump, Endpoint to) throws ConnectFailed {
        try {
            Channel ch = jump.getStreamForwarder(to.host(), to.port());
            InputStream in = ch.getInputStream();
            OutputStream out = ch.getOutputStream();
            ch.connect();
            return new Pipe() {
                @Override
                public InputStream in() {
                    return in;
                }

                @Override
                public OutputStream out() {
                    return out;
                }

                @Override
                public void close() {
                    ch.disconnect();
                }
            };
        } catch (JSchException | IOException failed) {
            throw new ConnectFailed("via the jump host to " + to + ": " + failed.getMessage());
        }
    }

    private static Session leg(Pipe sock, Endpoint at, Role role, KeptAccounts.Secret secret, Deps deps)
            throws ConnectFailed, InterruptedException {
        JSch jsch = new JSch();
        Answers answers = new Answers(at, role, secret, deps);
        try {
            if (secret.privateKey() != null) {
                jsch.addIdentity("kept", secret.privateKey().getBytes(StandardCharsets.UTF_8), null,
                        secret.passphrase() == null ? null : secret.passphrase().getBytes(StandardCharsets.UTF_8));
            }
            Session s = jsch.getSession(secret.username(), at.host(), at.port());
            s.setProxy(new Over(sock));
            s.setHostKeyRepository(new Verifier(at, role, deps, answers));
            s.setUserInfo(answers);
            s.setConfig("StrictHostKeyChecking", "yes");
            // Last, for a customer's old server that has nothing newer — what the app takes on a key domain. The key is pinned all the same.
            s.setConfig("server_host_key", JSch.getConfig("server_host_key") + ",ssh-rsa");
            s.setConfig("PubkeyAcceptedAlgorithms", JSch.getConfig("PubkeyAcceptedAlgorithms") + ",ssh-rsa");
            s.setConfig("PreferredAuthentications", "publickey,keyboard-interactive,password");
            s.setDaemonThread(true);
            s.connect();
            return s;
        } catch (JSchException | KeptPasswordAskedAgain failed) {
            if (answers.interrupted) {
                throw new InterruptedException();
            }
            throw new ConnectFailed(answers.refusal != null ? answers.refusal
                    : role.wire() + " " + at + ": " + failed.getMessage());
        }
    }

    // The relayed bytes as the socket JSch runs on — already open, so connecting is nothing.
    private record Over(Pipe pipe) implements Proxy {
        @Override
        public void connect(SocketFactory factory, String host, int port, int timeout) {
        }

        @Override
        public InputStream getInputStream() {
            return pipe.in();
        }

        @Override
        public OutputStream getOutputStream() {
            return pipe.out();
        }

        @Override
        public Socket getSocket() {
            return null;
        }

        @Override
        public void close() {
            quietly(pipe);
        }
    }

    // The one host key this leg may use: asked of the deps during the key exchange.
    private static final class Verifier implements HostKeyRepository {
        private final Endpoint at;
        private final Role role;
        private final Deps deps;
        private final Answers answers;

        Verifier(Endpoint at, Role role, Deps deps, Answers answers) {
            this.at = at;
            this.role = role;
            this.deps = deps;
            this.answers = answers;
        }

        @Override
        public int check(String host, byte[] key) {
            String fp = DomainHostKeys.fingerprint(key);
            try {
                if (deps.hostKey(role, at, fp)) {
                    return OK;
                }
                answers.refusal = Words.say("kept.hostKeyRefused", "host", at, "fingerprint", fp);
            } catch (AppLink.WaitExpired expired) {
                answers.refusal = expired.getMessage();
            } catch (InterruptedException interrupted) {
                answers.interrupted = true;
                Thread.currentThread().interrupt();
            } catch (IOException | RuntimeException failed) {
                answers.refusal = Words.say("kept.hostKeyUnchecked", "host", at);
            }
            return CHANGED;
        }

        @Override
        public void add(HostKey hostkey, UserInfo ui) {
        }

        @Override
        public void remove(String host, String type) {
        }

        @Override
        public void remove(String host, String type, byte[] key) {
        }

        @Override
        public String getKnownHostsRepositoryID() {
            return "quring";
        }

        @Override
        public HostKey[] getHostKey() {
            return new HostKey[0];
        }

        @Override
        public HostKey[] getHostKey(String host, String type) {
            return new HostKey[0];
        }
    }

    // Thrown through JSch, which ends the login on it: a cancelled answer is sent on as an empty one and the next method tried.
    private static final class KeptPasswordAskedAgain extends RuntimeException {
    }

    // The leg's answers: the kept password to a password question, the person's to any other (an OTP).
    private static final class Answers implements UserInfo, UIKeyboardInteractive {
        private final Endpoint at;
        private final Role role;
        private final KeptAccounts.Secret secret;
        private final Deps deps;
        volatile String refusal;
        volatile boolean interrupted;
        private boolean passwordGiven;

        Answers(Endpoint at, Role role, KeptAccounts.Secret secret, Deps deps) {
            this.at = at;
            this.role = role;
            this.secret = secret;
            this.deps = deps;
        }

        @Override
        public String[] promptKeyboardInteractive(String destination, String name, String instruction, String[] prompt, boolean[] echo) {
            String[] answers = new String[prompt.length];
            List<Integer> ask = new ArrayList<>();
            List<AppLink.Prompt> asked = new ArrayList<>();
            for (int i = 0; i < prompt.length; i++) {
                if (!echo[i] && secret.password() != null && asksKeptPassword(prompt[i])) {
                    giveKeptPassword();
                    answers[i] = secret.password();
                } else {
                    ask.add(i);
                    asked.add(new AppLink.Prompt(prompt[i], echo[i]));
                }
            }
            if (!ask.isEmpty()) {
                Optional<List<String>> got;
                try {
                    got = deps.prompt(role, instruction == null || instruction.isEmpty() ? at.host() : instruction, asked);
                } catch (InterruptedException e) {
                    interrupted = true;
                    Thread.currentThread().interrupt();
                    return null;
                } catch (IOException | RuntimeException e) {
                    refusal = e.getMessage();
                    return null;
                }
                if (got.isEmpty()) {
                    refusal = Words.say("kept.loginUnanswered");
                    return null;
                }
                for (int k = 0; k < ask.size(); k++) {
                    answers[ask.get(k)] = k < got.get().size() ? got.get().get(k) : "";
                }
            }
            for (int i = 0; i < answers.length; i++) {
                if (answers[i] == null) {
                    answers[i] = "";
                }
            }
            return answers;
        }

        @Override
        public String getPassword() {
            return secret.password();
        }

        @Override
        public boolean promptPassword(String message) {
            if (secret.password() == null) {
                return false;
            }
            giveKeptPassword();
            return true;
        }

        // Once per login, whichever method asks: JSch asks again after each refusal, and a repeated wrong password can lock the shared account.
        private void giveKeptPassword() {
            if (passwordGiven) {
                if (refusal == null) {
                    refusal = Words.say("kept.passwordAskedAgain", "host", at);
                }
                throw new KeptPasswordAskedAgain();
            }
            passwordGiven = true;
        }

        @Override
        public String getPassphrase() {
            return null;
        }

        @Override
        public boolean promptPassphrase(String message) {
            return false;
        }

        @Override
        public boolean promptYesNo(String message) {
            return false;
        }

        @Override
        public void showMessage(String message) {
        }
    }

    // ---- commands ----

    /** One command's end and both streams as kept. {@code exitCode} null: the channel closed with none. */
    record ExecOutcome(Integer exitCode, String signal, String stdout, String stderr) {
    }

    /** What the app keeps of each stream (its {@code LOCAL_CAPTURE_BYTES}) — the same head and tail, the same mark. */
    static final int CAPTURE_BYTES = 16 * 1024;
    // A sudo command's capture: its password is masked in what is kept, so the cut comes after, at the queue's own bound.
    private static final int SUDO_CAPTURE_BYTES = 4 * 1024 * 1024;
    private static final long CLOSE_WAIT_MS = 30_000;

    // sudo's own password prompt — "[sudo] password for user1:", "[sudo] user1의 암호:" — and nothing else's.
    private static final Pattern SUDO_PROMPT = Pattern.compile("\\[sudo\\][^\\n]*[:：]\\s*$");
    private static final Pattern SUDO_SORRY = Pattern.compile("Sorry, try again|죄송합니다");

    static String sudoAskedAgain() {
        return Words.say("kept.sudoAskedAgain");
    }

    /** One command — on a terminal answering sudo when it runs sudo and the account keeps a sudo password. */
    static ExecOutcome execCommand(Connection conn, String command, boolean runsSudo) throws JSchException, IOException {
        return conn.sudoPassword != null && !conn.sudoPassword.isEmpty() && runsSudo
                ? execAnsweringSudo(conn.target(), command, conn.sudoPassword)
                : exec(conn.target(), command);
    }

    /** The command with its stdin ended at once, so one that reads it finishes as under a script. */
    static ExecOutcome exec(Session s, String command) throws JSchException, IOException {
        ChannelExec ch = (ChannelExec) s.openChannel("exec");
        try {
            HeadTail out = new HeadTail(CAPTURE_BYTES);
            HeadTail err = new HeadTail(CAPTURE_BYTES);
            ch.setCommand(command.getBytes(StandardCharsets.UTF_8));
            ch.setErrStream(err, true);
            InputStream stdout = ch.getInputStream();
            OutputStream stdin = ch.getOutputStream();
            ch.connect();
            stdin.close();
            stdout.transferTo(out);
            waitClosed(ch);
            int code = ch.getExitStatus();
            return new ExecOutcome(code < 0 ? null : code, ch.getExitSignal(), out.text(), err.text());
        } finally {
            ch.disconnect();
        }
    }

    /**
     * Runs {@code command} on a terminal and answers sudo's own password prompt with the kept sudo password — a command sent without
     * a terminal cannot answer it. Only a prompt that starts with {@code [sudo]} is answered, and once per command: a second such
     * prompt, or sudo turning the password down, ends the command instead. The terminal merges stderr into stdout; its line ends are
     * made {@code \n}, and the password, should it appear, is masked.
     */
    static ExecOutcome execAnsweringSudo(Session s, String command, String password) throws JSchException, IOException {
        ChannelExec ch = (ChannelExec) s.openChannel("exec");
        try {
            Capture out = new Capture(SUDO_CAPTURE_BYTES);
            ch.setCommand(command.getBytes(StandardCharsets.UTF_8));
            ch.setPty(true);
            ch.setPtyType("dumb", 200, 50, 0, 0);
            ch.setErrStream(out, true);
            InputStream stdout = ch.getInputStream();
            OutputStream stdin = ch.getOutputStream();
            ch.connect();
            String pending = "";
            boolean answered = false;
            boolean refused = false;
            byte[] buf = new byte[8192];
            for (int n; (n = stdout.read(buf)) >= 0; ) {
                out.write(buf, 0, n);
                pending = pending + new String(buf, 0, n, StandardCharsets.UTF_8);
                pending = pending.length() > 512 ? pending.substring(pending.length() - 512) : pending;
                if (SUDO_SORRY.matcher(pending).find() || (answered && SUDO_PROMPT.matcher(pending).find())) {
                    refused = true;
                    break;
                }
                if (SUDO_PROMPT.matcher(pending).find()) {
                    pending = "";
                    answered = true;
                    stdin.write((password + "\n").getBytes(StandardCharsets.UTF_8));
                    stdin.flush();
                }
            }
            if (refused) {
                ch.disconnect();
            } else {
                waitClosed(ch);
            }
            int code = ch.getExitStatus();
            String text = out.text().replace("\r\n", "\n").replace(password, "••••");
            return new ExecOutcome(refused || code < 0 ? null : code, refused ? null : ch.getExitSignal(), text, refused ? sudoAskedAgain() : "");
        } finally {
            ch.disconnect();
        }
    }

    // The exit status comes just before the close; the stream's end may come first.
    private static void waitClosed(Channel ch) throws IOException, JSchException {
        long until = System.nanoTime() + CLOSE_WAIT_MS * 1_000_000;
        Session s = ch.getSession();
        while (!ch.isClosed() && s.isConnected() && System.nanoTime() < until) {
            try {
                Thread.sleep(5);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted while waiting for the command's end", e);
            }
        }
    }

    static void quietly(Closeable c) {
        try {
            c.close();
        } catch (IOException | RuntimeException e) {
            // Already gone.
        }
    }

    /** A stream's head and tail within {@code limit} bytes, the middle marked by its size — the app's own capture. */
    static final class HeadTail extends OutputStream {
        private final int limit;
        private final int half;
        private final ByteArrayOutputStream head = new ByteArrayOutputStream();
        private byte[] tail = new byte[0];
        private long total;

        HeadTail(int limit) {
            this.limit = limit;
            this.half = limit / 2;
        }

        @Override
        public synchronized void write(int b) {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public synchronized void write(byte[] b, int off, int len) {
            total += len;
            if (head.size() < half) {
                int take = Math.min(half - head.size(), len);
                head.write(b, off, take);
                off += take;
                len -= take;
            }
            if (len == 0) {
                return;
            }
            int keep = limit - half;
            byte[] joined = Arrays.copyOf(tail, tail.length + len);
            System.arraycopy(b, off, joined, tail.length, len);
            tail = joined.length > keep ? Arrays.copyOfRange(joined, joined.length - keep, joined.length) : joined;
        }

        synchronized String text() {
            byte[] h = head.toByteArray();
            if (total <= limit) {
                byte[] all = Arrays.copyOf(h, h.length + tail.length);
                System.arraycopy(tail, 0, all, h.length, tail.length);
                return new String(all, StandardCharsets.UTF_8);
            }
            long cut = total - h.length - tail.length;
            return new String(h, StandardCharsets.UTF_8) + "\n…[" + cut + " bytes cut]…\n" + new String(tail, StandardCharsets.UTF_8);
        }
    }

    // Head and tail of a stream within max bytes, the middle dropped — a bound so a runaway command cannot fill this process's memory.
    private static final class Capture extends OutputStream {
        private final int half;
        private final ByteArrayOutputStream head = new ByteArrayOutputStream();
        // Up to twice the tail's share before it is trimmed, so a long stream is copied once per half, not once per write.
        private final ByteArrayOutputStream tail = new ByteArrayOutputStream();
        private long dropped;

        Capture(int max) {
            this.half = max / 2;
        }

        @Override
        public synchronized void write(int b) {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public synchronized void write(byte[] b, int off, int len) {
            if (head.size() < half) {
                int take = Math.min(half - head.size(), len);
                head.write(b, off, take);
                off += take;
                len -= take;
            }
            tail.write(b, off, len);
            if (tail.size() > 2 * half) {
                trim();
            }
        }

        synchronized String text() {
            trim();
            String h = head.toString(StandardCharsets.UTF_8);
            String t = tail.toString(StandardCharsets.UTF_8);
            return dropped > 0 ? h + "\n…[" + dropped + " bytes not kept]…\n" + t : h + t;
        }

        private void trim() {
            if (tail.size() <= half) {
                return;
            }
            byte[] all = tail.toByteArray();
            dropped += all.length - half;
            tail.reset();
            tail.write(all, all.length - half, half);
        }
    }
}
