package com.daquv.quviagent.pccall;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.llm.egress.EgressTarget;
import com.daquv.quviagent.llm.egress.EgressTls;
import com.daquv.quviagent.mcpregistry.McpServers;
import com.daquv.quviagent.support.RenewingHttpClient;
import com.daquv.quviagent.words.Words;

import lombok.extern.slf4j.Slf4j;

/**
 * A delivery ({@code ship_send}) as quring takes it from its packager (RD-I34): the call is made only for a customer domain the person
 * may use with its agent switch on, always asked, and its package is read only from the creating server's own origin — by quring,
 * which hands it to the person's app on quring's own origin, or uploads it itself for a {@code password} domain. The address never
 * reaches the PC.
 *
 * <p>Contract: redirects are not followed — a redirect could leave the creator's origin.
 */
@Slf4j
@Component
public class ShipSends {

    /** What the app's capability header must name for a delivery to be listed to it. */
    public static final String CAPABILITY = "ship";
    private static final Pattern RANGE = Pattern.compile("bytes=\\d{1,18}-");
    private static final Duration CONNECT = Duration.ofSeconds(10);
    private static final Duration HEADERS = Duration.ofSeconds(60);
    // The request's timeout ends at the headers; this is the longest wait for the next bytes of the body.
    private static final Duration STALL = Duration.ofSeconds(60);

    /** Why the package could not be read — in words for the person and the creator. */
    public static final class Unreadable extends IOException {
        Unreadable(String message) {
            super(message);
        }
    }

    private final McpServers servers;
    private final PcCallUses uses;
    private final HttpClient http;
    private final Duration stall;

    @Autowired
    ShipSends(McpServers servers, ObjectProvider<PcCallUses> uses) {
        this(servers, uses.getIfAvailable(() -> PcCallUses.ALL),
                new RenewingHttpClient(() -> EgressTls.trust(HttpClient.newBuilder().connectTimeout(CONNECT)
                        .followRedirects(HttpClient.Redirect.NEVER), EgressTarget.CUSTOMER_BOUNDARY).build()), STALL);
    }

    ShipSends(McpServers servers, PcCallUses uses, HttpClient http, Duration stall) {
        this.servers = servers;
        this.uses = uses;
        this.http = http;
        this.stall = stall;
    }

    /**
     * The call a registered server asks to make, checked: its arguments, the domain for the turn's person, its package on the creator's
     * own origin; asked, and listed only to an app that runs deliveries.
     *
     * @throws PcCalls.Refused 400 for an argument, 403 for the domain
     */
    public PcCalls.NewCall admit(PcCalls.NewCall c) {
        if (c.unasked()) {
            throw new PcCalls.Refused(400, "a ship_send is always asked: auto must not be true");
        }
        ShipSendArgs args = ShipSendArgs.parse(c.arguments());
        if (!onOriginOf(c.server(), args.url())) {
            throw new PcCalls.Refused(400, "url must be on the creating server's own origin, as it is registered here");
        }
        String domain = c.target() == null ? "" : c.target().strip();
        String refused = domain.isEmpty() ? "target must name the customer domain" : uses.shipRefusal(domain, c.userId());
        if (refused != null) {
            throw new PcCalls.Refused(domain.isEmpty() ? 400 : 403, refused);
        }
        List<String> requires = new ArrayList<>(c.requires() == null ? List.of() : c.requires());
        if (!requires.contains(CAPABILITY)) {
            requires.add(CAPABILITY);
        }
        return new PcCalls.NewCall(c.sessionId(), c.userId(), c.server(), PcCalls.SHIP_SEND, domain, c.arguments(), false, c.judgement(),
                requires);
    }

    /**
     * The package as the creator answers for it now — {@code range}, a {@code bytes=N-} the app sent to take up its download, is
     * passed on; any other form is dropped. The caller closes the body; a read of it throws {@link Unreadable} when the creator stops
     * sending.
     *
     * @throws Unreadable the arguments no longer hold, the creator is no longer registered at that origin, or it cannot be reached
     */
    public HttpResponse<InputStream> open(PcCalls.ShipCall call, String range) throws IOException, InterruptedException {
        ShipSendArgs args = argsOf(call);
        HttpRequest.Builder req = HttpRequest.newBuilder(args.url()).timeout(HEADERS).header("Accept", "*/*").GET();
        if (range != null && RANGE.matcher(range.strip()).matches()) {
            req.header("Range", range.strip());
        }
        try {
            return http.send(req.build(), info -> HttpResponse.BodySubscribers.mapping(HttpResponse.BodySubscribers.ofInputStream(),
                    body -> new StallLimitedBody(body, stall, () -> stalled(call))));
        } catch (IOException e) {
            log.warn("[ship] the package of call {} could not be read from {}: {}", call.id(), call.server(), e.getClass().getSimpleName());
            throw new Unreadable(Words.say("ship.unread", "server", call.server(), "error", e.getClass().getSimpleName()));
        }
    }

    private Unreadable stalled(PcCalls.ShipCall call) {
        log.warn("[ship] the package of call {} stopped coming from {}: nothing for {}s", call.id(), call.server(), stall.toSeconds());
        return new Unreadable(Words.say("ship.stalled", "server", call.server(), "seconds", stall.toSeconds()));
    }

    /**
     * The whole package into {@code to}, checked against the call's size and sha256 as it arrives.
     *
     * @throws Unreadable it could not be read, or it is not the package the call names — {@code to} is then removed
     */
    public ShipSendArgs download(PcCalls.ShipCall call, Path to) throws IOException, InterruptedException {
        ShipSendArgs args = argsOf(call);
        HttpResponse<InputStream> res = open(call, null);
        try (InputStream in = res.body()) {
            if (res.statusCode() != 200) {
                throw new Unreadable(Words.say("ship.notGiven", "server", call.server(), "status", res.statusCode()));
            }
            MessageDigest sha = sha256();
            long total = 0;
            try (OutputStream out = Files.newOutputStream(to)) {
                byte[] buf = new byte[64 * 1024];
                for (int n; (n = in.read(buf)) >= 0; ) {
                    total += n;
                    if (total > args.size()) {
                        throw new Unreadable(Words.say("ship.largerThanAsked", "size", args.size()));
                    }
                    sha.update(buf, 0, n);
                    out.write(buf, 0, n);
                }
            }
            if (total != args.size()) {
                throw new Unreadable(Words.say("ship.sizeDiffers", "got", total, "size", args.size()));
            }
            String hash = HexFormat.of().formatHex(sha.digest());
            if (!hash.equals(args.sha256())) {
                throw new Unreadable(Words.say("ship.hashDiffers", "hash", hash));
            }
            return args;
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(to);
            throw e;
        }
    }

    /** The call's arguments, and its package's address still on its creator's registered origin. */
    ShipSendArgs argsOf(PcCalls.ShipCall call) throws Unreadable {
        ShipSendArgs args;
        try {
            args = ShipSendArgs.parse(call.arguments());
        } catch (PcCalls.Refused e) {
            throw new Unreadable(Words.say("ship.badArguments", "error", e.getMessage()));
        }
        if (!onOriginOf(call.server(), args.url())) {
            throw new Unreadable(Words.say("ship.serverGone", "server", call.server()));
        }
        return args;
    }

    private boolean onOriginOf(String server, URI url) {
        return servers.attachable().stream().filter(s -> s.name().equals(server)).findFirst().stream()
                .flatMap(s -> s.listed().stream()).anyMatch(listed -> ShipSendArgs.sameOrigin(url, listed));
    }

    public static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
