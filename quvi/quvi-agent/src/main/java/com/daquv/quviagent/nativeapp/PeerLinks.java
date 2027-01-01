package com.daquv.quviagent.nativeapp;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.InstanceKey;
import com.daquv.quviagent.coordination.InstanceRole;
import com.daquv.quviagent.llm.egress.EgressTls;
import com.daquv.quviagent.nativeapp.NativeLinks.Device;
import com.daquv.quviagent.nativeapp.NativeLinks.NetTag;
import com.daquv.quviagent.support.JsonMappers;

import lombok.extern.slf4j.Slf4j;

/**
 * Asks the other live instance which apps are linked to it, and opens connections through them ({@link PeerLinksController},
 * {@link NetRelaySocket}). An instance that does not answer within seconds has no links as far as this one can tell.
 */
@Slf4j
@Component
class PeerLinks implements OtherLinks {

    private static final Duration WAIT = Duration.ofSeconds(3);

    /** What an instance answers about one person's apps. */
    record Answer(String instance, String boot, List<Device> devices) {
    }

    private record Holder(URI address, Answer answer) {
    }

    private final InstanceRole role;
    private final InstanceKey key;
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(WAIT)
            .sslParameters(EgressTls.verifyingParameters()).build();

    PeerLinks(InstanceRole role, InstanceKey key) {
        this.role = role;
        this.key = key;
    }

    @Override
    public List<Device> devices(String userId) {
        return holder(userId).map(h -> h.answer().devices()).orElse(List.of());
    }

    /** The other instance the person's app is linked to. */
    Optional<AgentInstance> instanceOf(String userId) {
        return holder(userId).map(h -> new AgentInstance(h.answer().instance(), h.answer().boot()));
    }

    @Override
    public Optional<CompletableFuture<NetChannel>> openNet(String userId, String host, int port, NetTag tag, long readCap) {
        return holder(userId).map(h -> PeerChannel.open(http, URI.create(h.address().toString().replaceFirst("^http", "ws")
                + NetRelaySocket.PEER_PATH), key.authorization(), new PeerChannel.Ask(userId, host, port, tag, readCap)));
    }

    /** {@link AppAsks#here} on the instance the app is linked to. */
    AppAsks.Answer ask(String userId, AppAsks.Ask ask) {
        Holder h = holder(userId).orElse(null);
        if (h == null) {
            return AppAsks.Answer.NO_APP;
        }
        try {
            HttpResponse<String> answer = http.send(HttpRequest.newBuilder(URI.create(h.address() + AppAsksController.PEER_PATH + "?user="
                    + URLEncoder.encode(userId, StandardCharsets.UTF_8))).timeout(WAIT).header("Authorization", key.authorization())
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(JsonMappers.STORED.writeValueAsString(ask)))
                    .build(), HttpResponse.BodyHandlers.ofString());
            return answer.statusCode() == 200 ? JsonMappers.STORED.readValue(answer.body(), AppAsks.Answer.class) : AppAsks.Answer.TELLS_NOTHING;
        } catch (IOException e) {
            log.warn("[link] the instance at {} did not ask the app: {}", h.address().getAuthority(), e.toString());
            return AppAsks.Answer.TELLS_NOTHING;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return AppAsks.Answer.TELLS_NOTHING;
        }
    }

    private Optional<Holder> holder(String userId) {
        if (userId == null || !role.shared() || !key.isSet()) {
            return Optional.empty();
        }
        for (URI peer : role.otherAddresses()) {
            try {
                HttpResponse<String> answer = http.send(HttpRequest.newBuilder(URI.create(peer + PeerLinksController.PATH + "?user="
                        + URLEncoder.encode(userId, StandardCharsets.UTF_8))).timeout(WAIT)
                        .header("Authorization", key.authorization()).GET().build(), HttpResponse.BodyHandlers.ofString());
                // An instance of a version before this door answers 404.
                if (answer.statusCode() == 200) {
                    Answer a = JsonMappers.STORED.readValue(answer.body(), Answer.class);
                    if (!a.devices().isEmpty()) {
                        return Optional.of(new Holder(peer, a));
                    }
                }
            } catch (IOException e) {
                log.warn("[link] the instance at {} did not say which apps it holds: {}", peer.getAuthority(), e.toString());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Optional.empty();
            }
        }
        return Optional.empty();
    }
}
