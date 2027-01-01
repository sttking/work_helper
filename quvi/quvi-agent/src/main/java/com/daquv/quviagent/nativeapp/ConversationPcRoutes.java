package com.daquv.quviagent.nativeapp;

import java.io.InputStream;
import java.io.OutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.LongSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.mcp.PcRoute;
import com.daquv.quviagent.mcp.PcRouteUnavailable;
import com.daquv.quviagent.mcp.PcRouteUnavailable.Reason;
import com.daquv.quviagent.nativeapp.NativeLinks.From;
import com.daquv.quviagent.nativeapp.NativeLinks.NetTag;
import com.daquv.quviagent.store.SessionOwners;
import com.daquv.quviagent.store.SessionStore;

/**
 * The way a conversation's calls take to an MCP Server only a PC can reach: the same rules as the sandbox's network
 * ({@link NetRelayAdmission}) — the conversation can still run, its switch is on, the address is not public, its maker's app is linked.
 */
@Component
class ConversationPcRoutes implements PcRoute.Source {

    // A resource comes in one piece of up to 32 MB plus what TLS adds.
    private static final long READ_CAP = 40L * 1024 * 1024;
    // The app remembers only approvals, so a refused address would raise the approval window again at every request, turn and screen read.
    private static final long REFUSED_FOR_NANOS = TimeUnit.SECONDS.toNanos(60);

    private final SessionOwners owners;
    private final SessionStore sessions;
    private final SessionPcNets nets;
    private final NativeLinks links;
    private final Function<String, List<InetAddress>> resolve;
    private final LongSupplier nanos;
    // Held here and not in a Route: a Route lives for one turn or one screen read.
    private final Map<Asked, Refusal> refused = new ConcurrentHashMap<>();

    @Autowired
    ConversationPcRoutes(SessionOwners owners, SessionStore sessions, SessionPcNets nets, NativeLinks links) {
        this(owners, sessions, nets, links, NetAddresses.SYSTEM, System::nanoTime);
    }

    ConversationPcRoutes(SessionOwners owners, SessionStore sessions, SessionPcNets nets, NativeLinks links,
                         Function<String, List<InetAddress>> resolve, LongSupplier nanos) {
        this.owners = owners;
        this.sessions = sessions;
        this.nets = nets;
        this.links = links;
        this.resolve = resolve;
        this.nanos = nanos;
    }

    @Override
    public PcRoute of(String sessionId, String person) {
        return new Route(sessionId, person);
    }

    private record Asked(String sessionId, String person, String host, int port) {
    }

    private record Refusal(String words, long atNanos) {
    }

    private boolean stands(Refusal refusal) {
        return nanos.getAsLong() - refusal.atNanos() < REFUSED_FOR_NANOS;
    }

    private void remember(Asked asked, String words) {
        refused.values().removeIf(r -> !stands(r));
        refused.put(asked, new Refusal(words, nanos.getAsLong()));
    }

    private final class Route implements PcRoute {

        private final String sessionId;
        private final String person;

        Route(String sessionId, String person) {
            this.sessionId = sessionId;
            this.person = person;
        }

        @Override
        public String sessionId() {
            return sessionId;
        }

        @Override
        public PcRoute as(String other) {
            return new Route(sessionId, other);
        }

        @Override
        public void check(URI target) {
            admit(target);
        }

        @Override
        public Socket open(URI target) {
            String owner = admit(target);
            if (owner == null) {
                return null;
            }
            String title = sessions.find(sessionId, owner).map(SessionStore.SessionInfo::title).orElse(null);
            try {
                return new ChannelSocket(links.openNetAnywhere(owner, NetAddresses.bare(target.getHost()), portOf(target),
                        new NetTag(sessionId, title, From.MCP), READ_CAP).get());
            } catch (ExecutionException e) {
                // Anything else is the link going away, not the app's answer — the next request may find it linked again.
                if (!(e.getCause() instanceof LinkChannels.OpenFailed answer)) {
                    throw new PcRouteUnavailable((String) null);
                }
                remember(asked(target), answer.getMessage());
                throw new PcRouteUnavailable(answer.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new PcRouteUnavailable((String) null);
            }
        }

        /** @return the maker whose PC opens it, or null when the address is public and is reached directly */
        private String admit(URI target) {
            String owner = owners.of(sessionId).filter(s -> s.state() == SessionOwners.State.ACTIVE)
                    .map(SessionOwners.Standing::ownerId).orElseThrow(() -> new PcRouteUnavailable(Reason.ENDED));
            if (!nets.isOn(sessionId)) {
                throw new PcRouteUnavailable(Reason.SWITCH_OFF);
            }
            switch (NetAddresses.of(target.getHost(), resolve)) {
                case PUBLIC -> {
                    return null;
                }
                case LOCAL -> throw new PcRouteUnavailable(Reason.LOCAL_ADDRESS);
                default -> {
                }
            }
            // Over https the PC carries only what it cannot read; over http another participant's token would pass the maker's PC in the clear.
            if ("http".equalsIgnoreCase(target.getScheme()) && !owner.equals(person)) {
                throw new PcRouteUnavailable(Reason.OTHERS_TOKEN);
            }
            if (!links.isLinkedAnywhere(owner)) {
                throw new PcRouteUnavailable(Reason.NOT_LINKED);
            }
            Refusal before = refused.get(asked(target));
            if (before != null && stands(before)) {
                throw new PcRouteUnavailable(before.words());
            }
            return owner;
        }

        private Asked asked(URI target) {
            return new Asked(sessionId, person, NetAddresses.bare(target.getHost()), portOf(target));
        }
    }

    private static int portOf(URI target) {
        return target.getPort() >= 0 ? target.getPort() : "http".equalsIgnoreCase(target.getScheme()) ? 80 : 443;
    }

    /** A channel as the socket TLS and HTTP are made over — always connected, and its bounds are its caller's, not {@code SO_TIMEOUT}. */
    private static final class ChannelSocket extends Socket {

        private final NetChannel channel;
        private final OutputStream out = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                write(new byte[] {(byte) b}, 0, 1);
            }

            @Override
            public void write(byte[] bytes, int off, int len) throws IOException {
                channel.write(bytes, off, len);
            }
        };

        ChannelSocket(NetChannel channel) {
            this.channel = channel;
        }

        @Override
        public InputStream getInputStream() {
            return channel.input();
        }

        @Override
        public OutputStream getOutputStream() {
            return out;
        }

        @Override
        public boolean isConnected() {
            return true;
        }

        @Override
        public boolean isClosed() {
            return !channel.isOpen();
        }

        @Override
        public void setSoTimeout(int timeout) {
        }

        @Override
        public int getSoTimeout() {
            return 0;
        }

        @Override
        public void setTcpNoDelay(boolean on) {
        }

        @Override
        public void shutdownInput() {
        }

        @Override
        public void shutdownOutput() {
        }

        @Override
        public void close() {
            channel.close();
        }
    }
}
