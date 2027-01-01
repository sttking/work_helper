package com.daquv.quviagent.nativeapp;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.InstanceRole;
import com.daquv.quviagent.nativeapp.NativeLinks.Link;
import com.daquv.quviagent.store.SessionStore;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;

/**
 * Moves the desktop apps to the instance that opens new turns while this one finishes its own (SHL-C20). An app that said it can
 * hold two links is told {@code draining} and opens its second; every link nobody here needs any more is closed as a restart would
 * close it (1012), and the app comes back to the other instance by itself.
 *
 * <p>Contract: with one instance this does nothing. A drain may last hours: a link stays exactly as long as a turn its person is
 * in, a call this process took, or an open connection needs it.
 */
@Slf4j
@Component
class LinkDrain {

    private static final class Told {
        private final boolean handover;
        // How many looks in a row found this instance without the place.
        private int looks;

        Told(boolean handover) {
            this.handover = handover;
        }
    }

    private final NativeLinks links;
    private final String instance;
    private final BooleanSupplier opensTurns;
    private final Supplier<Set<String>> running;
    private final Supplier<List<LinkUse>> uses;
    private final Map<Link, Told> told = new WeakHashMap<>();
    private final ScheduledExecutorService timer;

    @Autowired
    LinkDrain(NativeLinks links, AgentInstance self, InstanceRole role, SessionStore sessions, ObjectProvider<LinkUse> uses,
              @Value("${quvi.agent.native.relay.drain-ms:5000}") long everyMs) {
        this(links, role.shared() ? self.instanceId() : null, role::opensTurns, sessions::peopleRunningHere,
                () -> uses.stream().toList(), role.shared() ? everyMs : 0);
    }

    /** @param instance this instance's name, or null when it is the only one @param everyMs 0 never looks by itself */
    LinkDrain(NativeLinks links, String instance, BooleanSupplier opensTurns, Supplier<Set<String>> running,
              Supplier<List<LinkUse>> uses, long everyMs) {
        this.links = links;
        this.instance = instance;
        this.opensTurns = opensTurns;
        this.running = running;
        this.uses = uses;
        if (instance == null || everyMs <= 0) {
            this.timer = null;
            return;
        }
        this.timer = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "native-link-drain");
            t.setDaemon(true);
            return t;
        });
        timer.scheduleWithFixedDelay(this::look, everyMs, everyMs, TimeUnit.MILLISECONDS);
    }

    static LinkDrain alone(NativeLinks links) {
        return new LinkDrain(links, null, () -> true, Set::of, List::of, 0);
    }

    @PreDestroy
    void stop() {
        if (timer != null) {
            timer.shutdownNow();
        }
    }

    /** This instance's name as the app is told it, or null when there is one instance. */
    String instance() {
        return instance;
    }

    /** A link was made. An app that can hold two is told at once when this is not the instance to stay on. */
    void linked(Link link, boolean handover) {
        if (instance == null) {
            return;
        }
        synchronized (told) {
            told.put(link, new Told(handover));
        }
        try {
            if (!opensTurns.getAsBoolean()) {
                leaving(link);
            }
        } catch (RuntimeException e) {
            log.warn("[link] whether this instance is draining is not known yet: {}", e.toString());
        }
    }

    void look() {
        try {
            List<Link> all = links.all();
            if (all.isEmpty()) {
                return;
            }
            if (opensTurns.getAsBoolean()) {
                synchronized (told) {
                    told.values().forEach(t -> t.looks = 0);
                }
                return;
            }
            Set<String> people = running.get();
            for (Link link : all) {
                // Never on the look that told it: the app opens its other link first, and an app of before gets as long for the
                // proxy in front to be switched.
                if (!leaving(link) || needed(link, people)) {
                    continue;
                }
                link.endsBecause("the server is being replaced and nothing here needs this app");
                NativeLinks.close(link, CloseStatus.SERVICE_RESTARTED);
                links.remove(link.raw);
            }
        } catch (RuntimeException e) {
            log.warn("[link] links not looked at while draining, again next time: {}", e.toString());
        }
    }

    private boolean needed(Link link, Set<String> running) {
        String person = link.device.userId();
        return running.contains(person) || link.channels.inUse() || uses.get().stream().anyMatch(u -> u.needed(person));
    }

    /** @return whether an earlier look already found it so */
    private boolean leaving(Link link) {
        Told t;
        synchronized (told) {
            t = told.computeIfAbsent(link, l -> new Told(false));
            t.looks++;
            if (t.looks > 1) {
                return true;
            }
        }
        if (t.handover) {
            link.send("{\"type\":\"draining\"}");
        }
        return false;
    }
}
