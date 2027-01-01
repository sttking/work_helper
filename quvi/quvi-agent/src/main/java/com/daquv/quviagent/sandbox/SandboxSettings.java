package com.daquv.quviagent.sandbox;

import java.time.Duration;

import org.springframework.core.env.Environment;

import com.daquv.quviagent.adapter.SandboxTier;

/**
 * 샌드박스 설정({@code quvi.agent.sandbox.*}). 단계 0 은 아래 값을 하나도 읽지 않는다.
 *
 * @param docker           docker 실행 파일(이름 또는 경로)
 * @param image            컨테이너 이미지. 대화의 컨테이너가 다른 이미지로 만들어졌으면 다음 구간에 컨테이너를 바꾼다(볼륨은 유지)
 * @param memory           컨테이너 메모리 상한({@code docker --memory} 값). 비면 상한 없음
 * @param cpus             컨테이너 CPU 상한({@code docker --cpus} 값). 비면 상한 없음
 * @param pidsLimit        컨테이너의 프로세스 수 상한. 0 이하면 상한 없음
 * @param tmpSize          컨테이너의 임시 공간({@code /tmp}, 메모리) 크기
 * @param idleTtl          이 시간 동안 쓰이지 않은 컨테이너는 멈춘다(볼륨은 유지). 0 이면 멈추지 않는다
 * @param stoppedTtl       멈춘 지 이 시간이 지난 컨테이너는 볼륨과 함께 지운다. 0 이면 지우지 않는다
 * @param user             컨테이너의 숫자 {@code uid:gid}. 비면 작업 공간 디렉토리의 소유자
 * @param connection       docker 데몬에 닿는 길 — 같은 박스의 소켓이든 다른 박스의 ssh·TLS tcp 든. 비면 agent 프로세스의 {@code DOCKER_*} 를 따른다
 * @param shared           인스턴스들이 같은 docker 를 본다. false 면 컨테이너는 만든 인스턴스의 것이다
 * @param network          비면 컨테이너는 네트워크가 없다. 배포가 이름을 주면 컨테이너는 그 docker 네트워크에만 붙는다 — 그 네트워크는 배포가 도구 서버 주소를
 *                         적은 곳에만 닿고 밖으로 나가지 않는 것이어야 한다. 이름이 다른 값으로 만든 컨테이너는 다음 구간에 바뀐다(볼륨은 유지)
 * @param packageMirror    비면 컨테이너는 패키지 레지스트리를 따로 고르지 않는다. 주면 go·npm·pip 이 그 pull-through 미러({@code <주소>/go}·{@code /npm/}·{@code /pypi/simple})를
 *                         쓰도록 환경에 넣는다 — 다른 값으로 만든 컨테이너는 다음 구간에 바뀐다(볼륨은 유지)
 * @param orchestratorImage  비면 Claude Code·Codex 가 자기 도구를 쓰는 컨테이너는 서지 않는다. 그 컨테이너의 이미지 — 오케스트레이터의 실행 파일과 사이드카가 든다. 표준
 *                         이미지는 그대로 작게 둔다(SBX-I15)
 * @param providerProxy    모델 제공자 앞의 내부 egress 프록시 하나의 주소(`http://host:port`) — 자기 도구를 쓰는 컨테이너에 프록시로 알려 준다. 비면 그 컨테이너는 서지 않는다(제공자에 닿을 길이 없다).
 *                         제공자 호스트로만 전달하는 것은 이 프록시를 세운 배포의 일이다(SBX-I14)
 * @param netRelayUrl      PC 경유 네트워크의 문 주소({@code ws://host:port}, 경로 없이) — 표준 이미지와 오케스트레이터 이미지의 컨테이너는 이 문을 쓰는 로컬 프록시를 환경에 건다. 비면 PC 경유 길은 없다
 *                         (스위치를 켜도 닿지 않는다). 다른 값으로 만든 컨테이너는 다음 구간에 바뀐다(볼륨은 유지)
 * @param netDirect        PC 를 거치지 않고 늘 직접 닿는 호스트 이름들(쉼표) — 패키지 미러·문 자신은 따로 적지 않아도 든다. GitHub 릴레이처럼 벽이 열어 둔 내부 이름은 여기 적는다
 * @param remoteDoorUrl    원격 호출의 문 주소({@code http://host:port}, 경로 없이) — 표준 이미지와 오케스트레이터 이미지의 컨테이너는 이 주소와 대화의 값을 환경에 받아 {@code ssh}·{@code scp}·
 *                         {@code secret} 이 거기에 묻는다. 비면 그 명령들은 원격 서버가 없다고 말한다. 다른 값으로 만든 컨테이너는 다음 구간에 바뀐다(볼륨은 유지)
 */
public record SandboxSettings(SandboxTier tier, String docker, String image, String memory, String cpus,
                              int pidsLimit, String tmpSize, Duration idleTtl, Duration stoppedTtl, String user,
                              DockerConnection connection, boolean shared, String network,
                              String packageMirror, String orchestratorImage, String providerProxy, String netRelayUrl,
                              String netDirect, String remoteDoorUrl, String orchestratorRelayUrl) {

    public static final String IMAGE_DEFAULT = "ghcr.io/daquv-core/quvi-agent-sandbox:latest";
    public static final String ORCHESTRATOR_IMAGE_DEFAULT = "ghcr.io/daquv-core/quvi-agent-orchestrator:latest";

    public SandboxSettings(SandboxTier tier, String docker, String image, String memory, String cpus, int pidsLimit,
                           String tmpSize, Duration idleTtl, Duration stoppedTtl, String user, DockerConnection connection,
                           boolean shared) {
        this(tier, docker, image, memory, cpus, pidsLimit, tmpSize, idleTtl, stoppedTtl, user, connection, shared, "", "", "", "");
    }

    public SandboxSettings(SandboxTier tier, String docker, String image, String memory, String cpus, int pidsLimit,
                           String tmpSize, Duration idleTtl, Duration stoppedTtl, String user, DockerConnection connection,
                           boolean shared, String network) {
        this(tier, docker, image, memory, cpus, pidsLimit, tmpSize, idleTtl, stoppedTtl, user, connection, shared, network, "", "", "");
    }

    public SandboxSettings(SandboxTier tier, String docker, String image, String memory, String cpus, int pidsLimit,
                           String tmpSize, Duration idleTtl, Duration stoppedTtl, String user, DockerConnection connection,
                           boolean shared, String network, String packageMirror) {
        this(tier, docker, image, memory, cpus, pidsLimit, tmpSize, idleTtl, stoppedTtl, user, connection, shared, network,
                packageMirror, "", "");
    }

    public SandboxSettings(SandboxTier tier, String docker, String image, String memory, String cpus, int pidsLimit,
                           String tmpSize, Duration idleTtl, Duration stoppedTtl, String user, DockerConnection connection,
                           boolean shared, String network, String packageMirror, String orchestratorImage, String providerProxy) {
        this(tier, docker, image, memory, cpus, pidsLimit, tmpSize, idleTtl, stoppedTtl, user, connection, shared, network,
                packageMirror, orchestratorImage, providerProxy, "", "");
    }

    public SandboxSettings(SandboxTier tier, String docker, String image, String memory, String cpus, int pidsLimit,
                           String tmpSize, Duration idleTtl, Duration stoppedTtl, String user, DockerConnection connection,
                           boolean shared, String network, String packageMirror, String orchestratorImage, String providerProxy,
                           String netRelayUrl, String netDirect) {
        this(tier, docker, image, memory, cpus, pidsLimit, tmpSize, idleTtl, stoppedTtl, user, connection, shared, network,
                packageMirror, orchestratorImage, providerProxy, netRelayUrl, netDirect, "", "");
    }

    public SandboxSettings(SandboxTier tier, String docker, String image, String memory, String cpus, int pidsLimit,
                           String tmpSize, Duration idleTtl, Duration stoppedTtl, String user, DockerConnection connection,
                           boolean shared, String network, String packageMirror, String orchestratorImage, String providerProxy,
                           String netRelayUrl, String netDirect, String remoteDoorUrl) {
        this(tier, docker, image, memory, cpus, pidsLimit, tmpSize, idleTtl, stoppedTtl, user, connection, shared, network,
                packageMirror, orchestratorImage, providerProxy, netRelayUrl, netDirect, remoteDoorUrl, "");
    }

    public SandboxSettings {
        if (tier == SandboxTier.TIER_2) {
            throw new IllegalArgumentException("sandbox tier pod 는 아직 없다 — none 또는 container");
        }
        if (tier == SandboxTier.TIER_1 && (image == null || image.isBlank())) {
            throw new IllegalArgumentException("quvi.agent.sandbox.image 가 필요하다");
        }
        docker = docker == null || docker.isBlank() ? "docker" : docker.trim();
        memory = memory == null ? "" : memory.trim();
        cpus = cpus == null ? "" : cpus.trim();
        tmpSize = tmpSize == null || tmpSize.isBlank() ? "64m" : tmpSize.trim();
        idleTtl = idleTtl == null ? Duration.ZERO : idleTtl;
        stoppedTtl = stoppedTtl == null ? Duration.ZERO : stoppedTtl;
        user = user == null ? "" : user.trim();
        connection = connection == null ? DockerConnection.local() : connection;
        network = network == null ? "" : network.trim();
        packageMirror = packageMirror == null ? "" : packageMirror.trim();
        packageMirror = packageMirror.endsWith("/") ? packageMirror.substring(0, packageMirror.length() - 1) : packageMirror;
        orchestratorImage = orchestratorImage == null ? "" : orchestratorImage.trim();
        providerProxy = providerProxy == null ? "" : providerProxy.trim();
        netRelayUrl = netRelayUrl == null ? "" : netRelayUrl.trim().replaceAll("/+$", "");
        netDirect = netDirect == null ? "" : netDirect.trim();
        remoteDoorUrl = remoteDoorUrl == null ? "" : remoteDoorUrl.trim().replaceAll("/+$", "");
        orchestratorRelayUrl = orchestratorRelayUrl == null ? "" : orchestratorRelayUrl.trim().replaceAll("/+$", "");
    }

    /** 컨테이너가 PC 경유 프록시를 쓸 수 있는가 — 컨테이너 단계이고 문의 주소가 있다. */
    public boolean netViaPcReady() {
        return tier == SandboxTier.TIER_1 && !netRelayUrl.isEmpty();
    }

    /** 컨테이너가 원격 호출의 문을 받을 수 있는가 — 컨테이너 단계이고 문의 주소가 있다. */
    public boolean remoteDoorReady() {
        return tier == SandboxTier.TIER_1 && !remoteDoorUrl.isEmpty();
    }

    /** Claude Code·Codex 가 자기 도구를 쓰는 컨테이너를 세울 수 있는가 — 컨테이너 단계이고 그 이미지와 제공자로 가는 길이 있다. */
    public boolean ownToolsReady() {
        return tier == SandboxTier.TIER_1 && !orchestratorImage.isEmpty() && !providerProxy.isEmpty();
    }

    public static SandboxSettings none() {
        return new SandboxSettings(SandboxTier.TIER_0, null, null, null, null, 0, null, null, null, null, null, false, "", "", "", "", "", "", "", "");
    }

    public static SandboxSettings read(Environment env) {
        String prefix = "quvi.agent.sandbox.";
        return new SandboxSettings(SandboxTier.ofWire(env.getProperty(prefix + "tier", "none").trim()),
                env.getProperty(prefix + "docker", "docker"), env.getProperty(prefix + "image", IMAGE_DEFAULT),
                env.getProperty(prefix + "memory", ""), env.getProperty(prefix + "cpus", "1"),
                env.getProperty(prefix + "pids-limit", Integer.class, 0), env.getProperty(prefix + "tmp-size", "64m"),
                Duration.ofMinutes(env.getProperty(prefix + "idle-ttl-minutes", Long.class, 120L)),
                Duration.ofDays(env.getProperty(prefix + "stopped-ttl-days", Long.class, 7L)),
                env.getProperty(prefix + "user", ""),
                new DockerConnection(env.getProperty(prefix + "docker-host", ""), env.getProperty(prefix + "docker-cert-path", ""),
                        env.getProperty(prefix + "docker-tls-verify", Boolean.class, false)),
                env.getProperty(prefix + "shared", Boolean.class, false),
                env.getProperty(prefix + "network", ""), env.getProperty(prefix + "package-mirror", ""),
                env.getProperty(prefix + "orchestrator-image", ORCHESTRATOR_IMAGE_DEFAULT),
                env.getProperty(prefix + "provider-proxy", ""), env.getProperty(prefix + "net-relay-url", ""),
                env.getProperty(prefix + "net-direct", ""), env.getProperty(prefix + "remote-door-url", ""),
                env.getProperty("quvi.agent.orchestrator.relay-url", ""));
    }
}
