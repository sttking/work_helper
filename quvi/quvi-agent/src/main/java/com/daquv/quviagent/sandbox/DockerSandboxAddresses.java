package com.daquv.quviagent.sandbox;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

import lombok.extern.slf4j.Slf4j;

/** docker 에 도는 대화 컨테이너를 라벨로 모아 그 네트워크 주소를 읽는다 — 주소를 DB 에 두지 않는다(컨테이너가 다시 뜨면 바뀐다). */
@Slf4j
final class DockerSandboxAddresses implements SandboxAddresses {

    private static final Duration DOCKER_TIMEOUT = Duration.ofSeconds(30);
    private static final Pattern IPV4 = Pattern.compile("(?:(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)");
    private static final Pattern IPV6_CHARS = Pattern.compile("[0-9a-fA-F:.]{2,45}");
    // 한 줄에 컨테이너 하나 — 도는지 | 주소들(쉼표) | 대화 id. 대화 id 가 마지막이라 그 안의 글자가 앞을 흩지 못한다.
    private static final String FORMAT = "{{.State.Running}}|{{range .NetworkSettings.Networks}}{{.IPAddress}},"
            + "{{.GlobalIPv6Address}},{{end}}|{{index .Config.Labels \"" + ContainerArgs.LABEL_SESSION + "\"}}";

    // 이 JVM 을 거치지 않은 변화(죽은 컨테이너, 손으로 띄운 것)를 이만큼 뒤에는 본다.
    static final Duration KEEP = Duration.ofSeconds(10);

    /** 한 번 읽은 목록 — 주소마다 그것을 쥔 대화들. {@code change} 는 읽기 시작할 때의 변경 번호다. */
    private record Listing(long change, long startedAt, CompletableFuture<Map<String, Set<String>>> held) {
    }

    private final ChangeTrackingDocker docker;
    private final boolean keeps;
    private final LongSupplier nanos;
    private Listing last;

    /**
     * @param docker 컨테이너를 띄우는 쪽과 같은 인스턴스여야 한다 — 다르면 바뀐 주소를 알지 못한다
     * @param shared 다른 인스턴스도 이 docker 에 컨테이너를 띄운다. 그 변화는 보이지 않으므로 목록을 두지 않고 매번 읽는다
     */
    DockerSandboxAddresses(ChangeTrackingDocker docker, boolean shared) {
        this(docker, shared, System::nanoTime);
    }

    DockerSandboxAddresses(ChangeTrackingDocker docker, boolean shared, LongSupplier nanos) {
        this.docker = docker;
        this.keeps = !shared;
        this.nanos = nanos;
    }

    @Override
    public Optional<String> conversationAt(String address) throws IOException {
        String wanted = normalized(address);
        if (wanted == null) {
            return Optional.empty();
        }
        OptionalLong change = keeps ? docker.settled() : OptionalLong.empty();
        if (change.isPresent()) {
            Map<String, Set<String>> held = kept(change.getAsLong());
            // 읽거나 기다리는 사이 컨테이너가 떴으면 그 목록의 주소는 이미 다른 대화의 것일 수 있다.
            if (change.equals(docker.settled())) {
                return only(held, wanted);
            }
        }
        return only(list(), wanted);
    }

    // 같은 목록을 동시에 묻는 요청은 한 번의 읽기를 나눠 갖는다.
    private Map<String, Set<String>> kept(long change) throws IOException {
        Listing listing;
        boolean mine = false;
        synchronized (this) {
            long now = nanos.getAsLong();
            if (last == null || last.change() != change || now - last.startedAt() >= KEEP.toNanos()
                    || last.held().isCompletedExceptionally()) {
                last = new Listing(change, now, new CompletableFuture<>());
                mine = true;
            }
            listing = last;
        }
        if (mine) {
            try {
                listing.held().complete(list());
            } catch (IOException | RuntimeException | Error e) {
                listing.held().completeExceptionally(e);
                throw e;
            }
        }
        try {
            return listing.held().get(2 * DOCKER_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SandboxUnavailableException("interrupted while waiting for the sandbox runtime", e);
        } catch (ExecutionException | TimeoutException e) {
            throw new SandboxUnavailableException("the sandbox runtime does not answer", e);
        }
    }

    private static Optional<String> only(Map<String, Set<String>> held, String wanted) {
        Set<String> conversations = held.getOrDefault(wanted, Set.of());
        if (conversations.size() > 1) {
            // 컨테이너 하나가 대화 하나라는 전제가 깨졌다 — 아무 쪽도 고르지 않는다.
            log.warn("[sandbox] one address is held by {} running containers; none is answered", conversations.size());
            return Optional.empty();
        }
        return conversations.stream().findFirst();
    }

    private Map<String, Set<String>> list() throws IOException {
        DockerResult listed = docker.run(List.of("ps", "--no-trunc", "--filter", "label=" + ContainerArgs.LABEL_SESSION,
                "--filter", "status=running", "--format", "{{.ID}}"), DOCKER_TIMEOUT);
        requireWhole(listed);
        List<String> ids = listed.output().lines().map(String::strip).filter(l -> !l.isEmpty()).toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<String> args = new ArrayList<>(List.of("inspect", "--type", "container", "--format", FORMAT));
        args.addAll(ids);
        DockerResult inspected = docker.run(args, DOCKER_TIMEOUT);
        requireWhole(inspected);
        Map<String, Set<String>> held = new HashMap<>();
        for (String line : inspected.output().split("\n")) {
            String[] part = line.strip().split("\\|", 3);
            if (part.length < 3 || !"true".equals(part[0]) || part[2].isEmpty()) {
                continue;
            }
            for (String own : part[1].split(",")) {
                String at = normalized(own);
                if (at != null) {
                    held.computeIfAbsent(at, k -> new TreeSet<>()).add(part[2]);
                }
            }
        }
        return held;
    }

    private static void requireWhole(DockerResult r) throws SandboxUnavailableException {
        if (!r.ok() || r.outputChars() > r.output().length()) {
            log.warn("[sandbox] docker did not list the containers: exit {} timedOut {}", r.exitCode(), r.timedOut());
            throw new SandboxUnavailableException("the sandbox runtime does not answer");
        }
    }

    /** 같은 주소가 같은 글이 되게 한다 — IPv6 는 쓰는 꼴(압축·대소문자)이 여럿이다. 주소가 아니면 null. 이름을 풀지 않는다. */
    static String normalized(String text) {
        if (text == null) {
            return null;
        }
        String s = text.strip();
        if (IPV4.matcher(s).matches()) {
            return s;
        }
        // 콜론이 든 글은 이름으로 풀리지 않고 IPv6 글자로만 읽힌다 — 이름 조회(DNS)가 일어나지 않는다.
        if (s.indexOf(':') < 0 || !IPV6_CHARS.matcher(s).matches()) {
            return null;
        }
        try {
            return InetAddress.getByName(s).getHostAddress().toLowerCase(Locale.ROOT);
        } catch (UnknownHostException e) {
            return null;
        }
    }
}
