package com.daquv.quviagent.remotedir;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;

import com.daquv.quviagent.contract.PcCallApi;
import com.daquv.quviagent.nativeapp.AppLink;
import com.daquv.quviagent.nativeapp.LinkCalls;
import com.daquv.quviagent.nativeapp.NetChannel;
import com.daquv.quviagent.pccall.PcCalls;
import com.daquv.quviagent.pccall.ShipSendArgs;
import com.daquv.quviagent.pccall.ShipSends;
import com.daquv.quviagent.remotedir.CustomerDomainAccess.UsableDomain;
import com.daquv.quviagent.remotedir.CustomerDomainStore.CustomerDomain;
import com.daquv.quviagent.remotedir.DomainHostKeys.Role;
import com.daquv.quviagent.remotedir.ReachFileReader.JumpTarget;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.PersonLanguage;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;

/**
 * The approved calls of a {@code password} domain, run in quring with its kept account (RD-I31) over the link of the app that asks
 * ({@code run_call}): once, claimed before it starts, after the agent switch, the authentication and the person's use are asked
 * again; stored and told as the app's own result would be. quring opens no connection of its own: every byte goes through the
 * person's app, to the domain's own target or its one customer-side jump host — on the {@code jump} route the app enters the jump
 * host as the person and forwards to the target.
 *
 * <p>Contract: a link lives on the instance whose process accepted its socket; everything here runs on that instance, and the
 * session ends with the link.
 */
@Slf4j
@Service
class KeptSessions implements LinkCalls {

    /** What a session was opened for: an approved call, or the person's own terminal or files pane. */
    static final String CALL = "tool";
    static final String SHELL = "shell";
    static final String FILES = "files";
    static final String NOT_WAITING = "not an approved call waiting to run";
    static final String ALREADY_RUNNING = "already running";

    /** Why a session was not opened — the call's error, in the person's words. */
    static final class SessionRefused extends Exception {
        SessionRefused(String message) {
            super(message);
        }
    }

    private static final Pattern BAD_HOST = Pattern.compile("[\\s/,@\\[\\]]|^[^:]*:[^:]*$");

    private final CustomerDomainStore domains;
    private final CustomerDomainAccess access;
    private final KeptAccounts accounts;
    private final DomainHostKeys hostKeys;
    private final DomainSessionRecords records;
    private final PcCalls calls;
    private final ShipSends ships;
    private final PersonLanguage languages;
    private final AtomicInteger threads = new AtomicInteger();
    private final ExecutorService runs = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "kept-session-" + threads.incrementAndGet());
        t.setDaemon(true);
        return t;
    });

    KeptSessions(CustomerDomainStore domains, CustomerDomainAccess access, KeptAccounts accounts, DomainHostKeys hostKeys,
                 DomainSessionRecords records, PcCalls calls, ShipSends ships, PersonLanguage languages) {
        this.languages = languages;
        this.domains = domains;
        this.access = access;
        this.accounts = accounts;
        this.hostKeys = hostKeys;
        this.records = records;
        this.calls = calls;
        this.ships = ships;
    }

    @PreDestroy
    void stop() {
        runs.shutdownNow();
    }

    @Override
    public void runCall(AppLink link, String callId) {
        runs.execute(() -> {
            try (Words.Scope spoken = languages.speakTo(link.userId())) {
                run(link, callId);
            } catch (RuntimeException e) {
                log.warn("[kept-session] run_call id={} failed: {}", callId, e.getClass().getSimpleName());
                answer(link, callId, false, e.getClass().getSimpleName());
            }
        });
    }

    /** Runs one approved call through {@code link}, once, and stores its result as the app's {@code POST /relay/:id/result} would. */
    void run(AppLink link, String callId) {
        Optional<PcCalls.ToRun> row = calls.toRun(callId, link.userId());
        if (row.isEmpty() || !(RemoteCalls.SHIP.equals(row.get().server()) || PcCalls.SHIP_SEND.equals(row.get().kind()))) {
            answer(link, callId, false, NOT_WAITING);
            return;
        }
        String refused = refusal(row.get(), link.userId());
        // Claimed before anything is done: of two devices or two instances, exactly one goes on.
        if (!calls.claimRun(callId, link.userId())) {
            answer(link, callId, false, ALREADY_RUNNING);
            return;
        }
        PcCallApi.Result outcome;
        if (refused != null) {
            outcome = failed(refused);
        } else {
            try {
                outcome = execute(link, row.get());
            } catch (SessionRefused | KeptRemoteRun.Refused | IOException e) {
                outcome = failed(e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                outcome = failed(Words.say("kept.stopped"));
            } catch (Exception e) {
                outcome = failed(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            }
        }
        Optional<PcCallApi.Resulted> stored = calls.result(callId, link.userId(), outcome);
        log.info("[kept-session] run_call id={} kind={} domain={} ok={} stored={}", callId, row.get().kind(), row.get().target(),
                outcome.ok(), stored.map(PcCallApi.Resulted::ok).orElse(false));
        answer(link, callId, Boolean.TRUE.equals(outcome.ok()), outcome.error());
    }

    // Why this call may not run now — null when it may. The agent switch, the authentication and the person's use, again.
    private String refusal(PcCalls.ToRun row, String userId) {
        Optional<CustomerDomain> d = domains.find(row.target());
        if (d.isEmpty() || !d.get().agentEnabled()) {
            return Words.say("kept.agentsNotAllowed", "domain", row.target());
        }
        if (!KeptAccounts.PASSWORD.equals(d.get().auth())) {
            return Words.say("kept.noPassword", "domain", row.target());
        }
        if (access.usable(row.target(), userId).isEmpty()) {
            return Words.say("kept.domainUnusable", "domain", row.target());
        }
        return null;
    }

    // One approved call: its exact command recorded, a connect, the call, a close.
    private PcCallApi.Result execute(AppLink link, PcCalls.ToRun row) throws Exception {
        if (PcCalls.SHIP_SEND.equals(row.kind())) {
            return shipSend(link, row);
        }
        JsonNode args = row.arguments() == null ? JsonMappers.DEFAULT.createObjectNode() : row.arguments();
        // A remote server call logs in with the domain's agent account where one is kept (RD-I8a).
        KeptAccounts.Kind kind = accounts.has(row.target(), KeptAccounts.Kind.AGENT) ? KeptAccounts.Kind.AGENT : KeptAccounts.Kind.SHARED;
        Opened opened = connect(link, row.target(), CALL, row.id(), kind);
        String reason = "done";
        try {
            ObjectNode line = JsonMappers.DEFAULT.createObjectNode().put("tool", row.kind()).put("account", kind.wire());
            args.fields().forEachRemaining(f -> line.set(f.getKey(), f.getValue()));
            records.input(opened.session(), line.toString());
            return KeptRemoteRun.run(opened.conn(), row.kind(), args, () -> pushed(row.id(), link.userId()));
        } catch (Exception e) {
            reason = "failed: " + e.getMessage();
            throw e;
        } finally {
            opened.end(records, reason);
        }
    }

    /**
     * A delivery on a {@code password} domain (RD-I34): quring reads the package from its creator, checks its size and sha256, uploads
     * it with the people's shared account through the person's app — taken up again from a checked part when a cut one is there —
     * and checks it on the target, reporting each stage as the app's reports do. Nothing is downloaded on the PC.
     */
    private PcCallApi.Result shipSend(AppLink link, PcCalls.ToRun row) throws Exception {
        PcCalls.ShipCall call = new PcCalls.ShipCall(row.id(), row.server(), link.userId(), row.target(), row.arguments());
        String device = cut(Words.say("kept.device", "device", link.device()), 128);
        Path file = Files.createTempFile("quring-ship-", ".pkg");
        try {
            report(call, device, "DOWNLOADING", null, null, null, null);
            ShipSendArgs args = ships.download(call, file);
            report(call, device, "DOWNLOADED", null, null, null, null);
            CustomerDomain d = domains.find(row.target()).orElseThrow(() -> new SessionRefused(Words.say("kept.noSettings", "domain", row.target())));
            Opened opened = connect(link, row.target(), CALL, row.id(), KeptAccounts.Kind.SHARED);
            String reason = "done";
            try {
                String asked = d.targetDir().replaceFirst("/+$", "") + "/" + args.name();
                records.input(opened.session(), JsonMappers.DEFAULT.createObjectNode().put("tool", PcCalls.SHIP_SEND).put("upload", asked)
                        .put("size", args.size()).put("sha256", args.sha256()).toString());
                ShipProgress progress = new ShipProgress(call, device);
                KeptShipUpload.Uploaded up = KeptShipUpload.upload(opened.conn(), file, d.targetDir(), args.name(), args.size(), args.sha256(),
                        progress);
                report(call, device, "DONE", null, up.remoteVerified(), args.size(), up.resumedFrom());
                return new PcCallApi.Result(true, null, Words.say("kept.shipped", "label", args.label(), "host", d.targetHost(), "path", up.remote(), "hash", (up.remoteVerified() ? Words.say("kept.hashChecked") : Words.say("kept.hashUnchecked")), "resumed", (up.resumedFrom() > 0 ? Words.say("kept.resumedFrom", "bytes", up.resumedFrom()) : "")), null, null);
            } catch (Exception e) {
                reason = "failed: " + e.getMessage();
                throw e;
            } finally {
                opened.end(records, reason);
            }
        } catch (Exception e) {
            report(call, device, "FAILED", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(), null, null, null);
            throw e;
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private void report(PcCalls.ShipCall call, String device, String stage, String error, Boolean verified, Long sent, Long from) {
        try {
            calls.report(call.id(), call.userId(), new PcCallApi.ShipReport(stage, device, error, verified, sent, from));
        } catch (RuntimeException e) {
            log.warn("[kept-session] ship report not written id={} stage={}: {}", call.id(), stage, e.getClass().getSimpleName());
        }
    }

    // The upload's place in the call's record — written every few seconds, not per write request.
    private final class ShipProgress implements KeptShipUpload.Progress {
        private static final long EVERY_MS = 10_000;
        private final PcCalls.ShipCall call;
        private final String device;
        private long written;

        ShipProgress(PcCalls.ShipCall call, String device) {
            this.call = call;
            this.device = device;
        }

        @Override
        public void uploading(long resumedFrom) {
            report(call, device, "UPLOADING", null, null, resumedFrom, resumedFrom);
            written = System.currentTimeMillis();
        }

        @Override
        public void sent(long bytes) {
            long now = System.currentTimeMillis();
            if (now - written < EVERY_MS) {
                return;
            }
            written = now;
            try {
                calls.progress(call.id(), bytes);
            } catch (RuntimeException e) {
                log.warn("[kept-session] ship progress not written id={}: {}", call.id(), e.getClass().getSimpleName());
            }
        }

        @Override
        public void verifying() {
            report(call, device, "VERIFYING", null, null, null, null);
        }
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    private byte[] pushed(String callId, String userId) throws IOException {
        PcCalls.PushContent found = calls.pushContent(callId, userId);
        return found instanceof PcCalls.PushContent.Here here ? Files.readAllBytes(here.file()) : null;
    }

    /** An open session: its connection, the domain's directory, and its record. */
    record Opened(KeptSsh.Connection conn, String dir, Runnable off, DomainSessionRecords.Opened session) {
        void end(DomainSessionRecords records, String reason) {
            off.run();
            conn.close();
            records.close(session, reason);
        }
    }

    /**
     * A session for the link's person on {@code domainName} — refused in words when the domain is not a {@code password} one the
     * person may use, its addresses cannot be read, no account is kept, or its route cannot be used now.
     */
    Opened connect(AppLink link, String domainName, String sessionKind, String callId, KeptAccounts.Kind kind) throws SessionRefused, IOException {
        Optional<CustomerDomain> found = domains.find(domainName);
        if (found.isEmpty() || !KeptAccounts.PASSWORD.equals(found.get().auth())) {
            throw new SessionRefused(Words.say("kept.notKept", "domain", domainName));
        }
        CustomerDomain d = found.get();
        Optional<UsableDomain> usable = access.usable(d.name(), link.userId());
        if (usable.isEmpty()) {
            throw new SessionRefused(Words.say("kept.notYours", "domain", domainName));
        }
        KeptSsh.Endpoints e = endpointsOf(d);
        Optional<KeptAccounts.Opened> account = accounts.open(d.name(), kind);
        if (account.isEmpty()) {
            throw new SessionRefused(kind == KeptAccounts.Kind.AGENT ? Words.say("kept.agentAccountUnread", "domain", domainName)
                    : Words.say("kept.noAccount", "domain", domainName));
        }
        if (CustomerDomainAccess.ROUTE_JUMP.equals(usable.get().route())) {
            String problem = jumpRouteProblem(e, usable.get().row());
            if (problem != null) {
                throw new SessionRefused(domainName + ": " + problem);
            }
        }
        DomainSessionRecords.Opened session = records.open(d.name(), link.userId(), link.device(), sessionKind, callId);
        try {
            KeptSsh.Connection conn = KeptSsh.connect(e, account.get(), new KeptSsh.Deps() {
                @Override
                public KeptSsh.Pipe open(String host, int port) throws IOException {
                    // quring asks the PC for nothing but the domain's own addresses.
                    if (!isDomainEndpoint(e, host, port)) {
                        throw new IOException("not an address of the domain");
                    }
                    return pipe(link, d.name(), host, port);
                }

                @Override
                public boolean hostKey(Role role, KeptSsh.Endpoint at, String fingerprint) throws IOException, InterruptedException {
                    DomainHostKeys.Verdict v = hostKeys.verdict(d.name(), role, at.host(), at.port(), fingerprint);
                    if (v != DomainHostKeys.Verdict.UNPINNED) {
                        return v == DomainHostKeys.Verdict.MATCH;
                    }
                    if (!link.confirmHostKey(d.name(), at.host(), fingerprint)) {
                        return false;
                    }
                    return hostKeys.pin(d.name(), role, at.host(), at.port(), fingerprint, link.userId()) == DomainHostKeys.Verdict.MATCH;
                }

                @Override
                public Optional<List<String>> prompt(Role role, String title, List<AppLink.Prompt> prompts)
                        throws IOException, InterruptedException {
                    return link.prompt(d.name(), d.name() + " (" + (role == Role.JUMP ? Words.say("kept.jumpHost") : Words.say("kept.target")) + ") — " + title, prompts);
                }
            });
            Runnable off = link.whenEnded(conn::close);
            return new Opened(conn, d.targetDir(), off, session);
        } catch (KeptSsh.ConnectFailed failed) {
            records.close(session, "connect failed: " + failed.getMessage());
            throw failed;
        }
    }

    // A connection from the person's PC, as the bytes the session runs on.
    private static KeptSsh.Pipe pipe(AppLink link, String domain, String host, int port) throws IOException {
        NetChannel channel;
        try {
            channel = link.openDomain(domain, host, port).get();
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            throw new IOException(host + ":" + port + ": " + cause.getMessage(), cause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while the app opened " + host + ":" + port, e);
        }
        OutputStream out = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                channel.write(new byte[] {(byte) b}, 0, 1);
            }

            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                channel.write(b, off, len);
            }
        };
        return new KeptSsh.Pipe() {
            @Override
            public InputStream in() {
                return channel.input();
            }

            @Override
            public OutputStream out() {
                return out;
            }

            @Override
            public void close() {
                channel.close();
            }
        };
    }

    /** Why a session cannot be opened now on a {@code password} domain its person may use, in their words — null when it can. */
    static String unavailable(UsableDomain usable, boolean kept) {
        if (!kept) {
            return Words.say("kept.noAccountYet");
        }
        try {
            KeptSsh.Endpoints e = endpointsOf(usable.domain());
            return CustomerDomainAccess.ROUTE_JUMP.equals(usable.route()) ? jumpRouteProblem(e, usable.row()) : null;
        } catch (SessionRefused refused) {
            return refused.getMessage();
        }
    }

    /** The domain's target and its one customer-side jump host, or why it has none usable here. */
    static KeptSsh.Endpoints endpointsOf(CustomerDomain d) throws SessionRefused {
        if (d.jump() != null && d.jump().host().contains(",")) {
            throw new SessionRefused(Words.say("kept.manyJumps", "domain", d.name()));
        }
        if (d.targetHost().isBlank() || BAD_HOST.matcher(d.targetHost()).find()
                || (d.jump() != null && (d.jump().host().isBlank() || BAD_HOST.matcher(d.jump().host()).find()))) {
            throw new SessionRefused(Words.say("kept.targetUnread", "domain", d.name()));
        }
        KeptSsh.Endpoint jump = d.jump() == null ? null : new KeptSsh.Endpoint(d.jump().host(), d.jump().port());
        return new KeptSsh.Endpoints(new KeptSsh.Endpoint(d.targetHost(), d.targetPort()), jump, d.targetDir());
    }

    /**
     * Why a {@code password} domain cannot use the {@code jump} route — null when it can. On that route the person's app enters the
     * jump host with its own certificate and forwards to the domain's target, which must be an address the reach file opened there:
     * so the domain names no customer-side jump host, and its target is one of the row's targets (or, without them, its address).
     */
    static String jumpRouteProblem(KeptSsh.Endpoints e, ReachFileReader.ReachRow row) {
        if (row.jump() == null) {
            return Words.say("kept.noJumpInReach");
        }
        if (e.jump() != null) {
            return Words.say("kept.jumpTwice");
        }
        List<JumpTarget> opened = row.targets() != null && !row.targets().isEmpty() ? row.targets()
                : List.of(new JumpTarget(row.address(), row.port(), null));
        boolean listed = opened.stream().anyMatch(t -> t.address().equalsIgnoreCase(e.target().host()) && t.port() == e.target().port());
        if (!listed) {
            String all = String.join(", ", opened.stream().map(t -> t.address() + ":" + t.port()).toList());
            return Words.say("kept.targetDiffers", "target", e.target(), "all", all);
        }
        return null;
    }

    static boolean isDomainEndpoint(KeptSsh.Endpoints e, String host, int port) {
        return same(e.target(), host, port) || same(e.jump(), host, port);
    }

    private static boolean same(KeptSsh.Endpoint x, String host, int port) {
        return x != null && x.host().equalsIgnoreCase(host) && x.port() == port;
    }

    private static PcCallApi.Result failed(String error) {
        return new PcCallApi.Result(false, null, null, null, error);
    }

    private static void answer(AppLink link, String callId, boolean ok, String error) {
        ObjectNode m = JsonMappers.DEFAULT.createObjectNode().put("type", "run_result").put("relayCallId", callId).put("ok", ok);
        if (error != null) {
            m.put("error", error);
        }
        link.send(m.toString());
    }
}
