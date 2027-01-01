package com.daquv.quviagent.nativeapp;

import java.net.InetAddress;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.store.SessionOwners;
import com.daquv.quviagent.store.SessionStore;

/**
 * Whether one connection of a conversation's sandbox may go through the person's PC, judged when it is asked for: the token names a
 * conversation that can still run, its switch is on, the address is one that goes through the PC, and its maker's app is linked now.
 * A refusal is a status with one line of text, which the sandbox's proxy hands its client.
 */
@Component
class NetRelayAdmission {

    /** What the PC is asked to open, and for whom. */
    record Admitted(String sessionId, String ownerId, String title, String host, int port) {
    }

    record Refused(HttpStatus status, String line) {
    }

    /** Exactly one of the two is set. */
    record Answer(Admitted admitted, Refused refused) {
        static Answer admit(Admitted a) {
            return new Answer(a, null);
        }

        static Answer refuse(HttpStatus status, String line) {
            return new Answer(null, new Refused(status, line));
        }
    }

    static final String BAD_ADDRESS = "The address (host and port) cannot be read.";
    static final String BAD_TOKEN = "This token does not carry the network through the PC for a conversation that can still run.";
    static final String OFF = "The conversation's network through the PC is off: its maker asks their own agent to turn it on "
            + "for this session, and then addresses that are not public are reached through their PC.";
    static final String PUBLIC = "Public addresses do not go through the PC; connect to them directly.";
    static final String LOCAL = "Loopback and link-local addresses do not go through the PC.";
    static final String NOT_LINKED = "The person's desktop app is not linked to this server; they start it and sign in, and then it connects.";

    // A host as it is written in a URL: no path, credentials or whitespace.
    private static final Pattern UNSAFE_HOST = Pattern.compile("[\\s/\\\\@]");

    private final NetRelayToken tokens;
    private final SessionOwners owners;
    private final SessionStore sessions;
    private final SessionPcNets nets;
    private final NativeLinks links;
    private final Function<String, List<InetAddress>> resolve;

    @Autowired
    NetRelayAdmission(NetRelayToken tokens, SessionOwners owners, SessionStore sessions, SessionPcNets nets, NativeLinks links) {
        this(tokens, owners, sessions, nets, links, NetAddresses.SYSTEM);
    }

    NetRelayAdmission(NetRelayToken tokens, SessionOwners owners, SessionStore sessions, SessionPcNets nets, NativeLinks links,
                      Function<String, List<InetAddress>> resolve) {
        this.tokens = tokens;
        this.owners = owners;
        this.sessions = sessions;
        this.nets = nets;
        this.links = links;
        this.resolve = resolve;
    }

    Answer admit(String authorization, String hostParam, String portParam) {
        String host = NetAddresses.bare(hostParam);
        int port = portOf(portParam);
        if (host.isEmpty() || host.length() > 255 || UNSAFE_HOST.matcher(host).find() || port < 1) {
            return Answer.refuse(HttpStatus.BAD_REQUEST, BAD_ADDRESS);
        }
        String bearer = authorization != null && authorization.startsWith("Bearer ") ? authorization.substring(7).trim() : null;
        Optional<String> sessionId = bearer == null ? Optional.empty() : tokens.sessionOf(bearer);
        Optional<SessionOwners.Standing> standing = sessionId.flatMap(owners::of)
                .filter(s -> s.state() == SessionOwners.State.ACTIVE && s.ownerId() != null);
        if (standing.isEmpty()) {
            return Answer.refuse(HttpStatus.UNAUTHORIZED, BAD_TOKEN);
        }
        if (!nets.isOn(sessionId.get())) {
            return Answer.refuse(HttpStatus.FORBIDDEN, OFF);
        }
        switch (NetAddresses.of(host, resolve)) {
            case PUBLIC -> {
                return Answer.refuse(HttpStatus.FORBIDDEN, PUBLIC);
            }
            case LOCAL -> {
                return Answer.refuse(HttpStatus.FORBIDDEN, LOCAL);
            }
            default -> {
            }
        }
        String owner = standing.get().ownerId();
        if (!links.isLinkedAnywhere(owner)) {
            return Answer.refuse(HttpStatus.FORBIDDEN, NOT_LINKED);
        }
        String title = sessions.find(sessionId.get(), owner).map(SessionStore.SessionInfo::title).orElse(null);
        return Answer.admit(new Admitted(sessionId.get(), owner, title, host, port));
    }

    private static int portOf(String text) {
        try {
            int p = Integer.parseInt(text == null ? "" : text.trim());
            return p >= 1 && p <= 65535 ? p : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
