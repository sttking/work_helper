package com.daquv.quviagent.adapter.claude;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;

import com.daquv.quviagent.adapter.Capabilities;
import com.daquv.quviagent.adapter.Lease;
import com.daquv.quviagent.adapter.LeaseOutcome;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorAdapter;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.sandbox.BareHome;
import com.daquv.quviagent.adapter.process.LocalSessionProcess;
import com.daquv.quviagent.adapter.process.ProcessSpec;
import com.daquv.quviagent.adapter.process.SessionProcess;
import com.daquv.quviagent.adapter.process.SessionProcessLauncher;

/**
 * {@code claude} 어댑터 — Claude(Agent SDK) 세션을 쥔 사이드카에 줄 단위 wire(orchestrator-wire v1)로 붙는다. 도구는 릴레이 하나만
 * 만난다: 사이드카가 받는 것은 릴레이의 고정 주소와 그 턴의 일회용 토큰이고, 사람의 quvi 토큰과 LLM 키는 사이드카로 가지 않는다.
 *
 * <p>계약: 사이드카의 환경은 {@link ClaudeSettings#passEnv()} 의 이름과 임대(설정 디렉토리 또는 장기 토큰)뿐이다 — 이 프로세스의
 * 환경은 이어주지 않는다. 대화는 임대에 고정되어, 이어 열 때 같은 임대(같은 자격 디렉토리)를 줘야 세션 기록이 이어진다. 켜는 조건은
 * 이 클래스가 정하지 않는다({@link Capabilities}·{@code ServerCapabilities} 가 말하는 단계 규칙 그대로).
 */
public final class ClaudeAdapter implements OrchestratorAdapter {

    public static final String ID = "claude";

    // 서브에이전트는 Claude 자신의 것을 task 항목으로 옮긴다. 모델 즉시 전환은 이 어댑터가 아직 옮기지 않는다.
    private static final Capabilities CAPABILITIES = new Capabilities(true, true, true, false,
            true, true, true, true, false, true, "process");

    /** 컨테이너 안에서 사이드카를 띄우는 명령 — 오케스트레이터의 이미지에 사이드카가 이 자리에 있다. */
    static final List<String> IN_WALL_COMMAND = List.of("node", "/opt/quring/sidecar/claude/dist/attach.js");
    static final String IN_WALL_SOCKET_DIR = "/tmp/quring-sidecar";

    private final Supplier<ClaudeSettings> settingsSource;
    // null 이면 벽 안에서만 연다 — 대화의 작업 공간 실행기가 오케스트레이터의 컨테이너에서 통로를 띄운다(AGH-I30).
    private final SessionProcessLauncher launcher;
    private final Clock clock;
    private final Function<String, String> environment;
    // 사람·Universe → 그 사람에게 그림 첨부가 열렸는가(하한선과 배포 설정).
    private final BiPredicate<String, Long> imageAttachments;

    public ClaudeAdapter(ClaudeSettings settings) {
        this(settings, LocalSessionProcess.launcher(), Clock.systemUTC(), System::getenv);
    }

    /** 컨테이너 벽 안에서만 일하는 어댑터 — 벽이 없는 대화(샌드박스 단계 none)에서는 열리지 않는다. */
    public static ClaudeAdapter inWall(ClaudeSettings settings, Clock clock) {
        return new ClaudeAdapter(settings, null, clock, name -> null);
    }

    /** 컨테이너 벽 안에서만 일하는 어댑터 — 세션을 열 때마다 최신 설정을 읽는다. */
    public static ClaudeAdapter inWall(Supplier<ClaudeSettings> settingsSource, Clock clock) {
        return new ClaudeAdapter(settingsSource, null, clock, name -> null);
    }

    /**
     * @param launcher    사이드카를 띄우는 곳 — 로컬 프로세스, 또는 샌드박스 단계 1 의 컨테이너 안
     * @param environment 이 프로세스의 환경변수를 읽는 곳 — {@link ClaudeSettings#passEnv()} 의 이름만 읽는다
     */
    public ClaudeAdapter(ClaudeSettings settings, SessionProcessLauncher launcher, Clock clock,
                         Function<String, String> environment) {
        this(() -> settings == null ? ClaudeSettings.DEFAULT : settings, launcher, clock, environment);
    }

    public ClaudeAdapter(Supplier<ClaudeSettings> settingsSource, SessionProcessLauncher launcher, Clock clock,
                         Function<String, String> environment) {
        this(settingsSource, launcher, clock, environment, (person, universeId) -> false);
    }

    private ClaudeAdapter(Supplier<ClaudeSettings> settingsSource, SessionProcessLauncher launcher, Clock clock,
                          Function<String, String> environment, BiPredicate<String, Long> imageAttachments) {
        this.settingsSource = settingsSource == null ? () -> ClaudeSettings.DEFAULT : settingsSource;
        this.launcher = launcher;
        this.clock = clock;
        this.environment = environment;
        this.imageAttachments = imageAttachments;
    }

    public ClaudeAdapter withImageAttachments(BiPredicate<String, Long> imageAttachments) {
        return new ClaudeAdapter(settingsSource, launcher, clock, environment, imageAttachments);
    }

    // Claude 모델은 모두 그림을 읽고 벽 안의 Read 로 첨부를 연다 — 자체 루프처럼 모델에 물어볼 것이 없다.
    @Override
    public boolean takesImages(String person, Long universeId) {
        return imageAttachments.test(person, universeId);
    }

    private ClaudeSettings currentSettings() {
        ClaudeSettings current = settingsSource.get();
        return current == null ? ClaudeSettings.DEFAULT : current;
    }

    // 대화가 고른 모델·effort 가 배포의 설정을 갈음한다.
    private ClaudeSettings settingsFor(OpenRequest request) {
        ClaudeSettings current = currentSettings();
        TurnSetup chosen = request.setup();
        if (chosen.model() != null) {
            current = current.withModel(chosen.model());
        }
        return chosen.effort() == null ? current : current.withEffort(chosen.effort());
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public boolean keepsOwnSessionId() {
        return true;
    }

    @Override
    public Capabilities capabilities() {
        return CAPABILITIES;
    }

    @Override
    public OrchestratorSession open(OpenRequest request) {
        // 이 오케스트레이터는 릴레이의 주소로 붙는다 — 뒤에 서버가 없는 자리(McpEntry.none)는 붙을 곳이 아니다.
        if (request.relay().address() == null) {
            throw new IllegalArgumentException("claude 어댑터는 릴레이의 주소가 있어야 연다");
        }
        Lease lease = request.credentials().acquire(request.owner(), request.sessionId(),
                request.orchestratorSessionId().orElse(null));
        if (!(lease instanceof ClaudeLease claudeLease)) {
            throw new IllegalArgumentException("claude 어댑터는 Claude 자격(설정 디렉토리 또는 장기 토큰)의 임대가 필요하다");
        }
        String slot = slot(request.sessionId());
        if (launcher == null) {
            return openInWall(request, claudeLease, slot);
        }
        ClaudeSettings current = settingsFor(request);
        ProcessSpec spec = new ProcessSpec(current.sidecarCommand(), environmentFor(claudeLease, slot, current),
                current.workDir());
        SessionProcess process;
        try {
            prepareStateDir(current);
            process = launcher.start(spec);
        } catch (IOException e) {
            request.credentials().release(lease, LeaseOutcome.DONE);
            throw new IllegalStateException("사이드카를 띄우지 못했다", e);
        }
        ClaudeSession session = new ClaudeSession(process, current, currentSettings().model(), request.credentials(), lease, clock,
                this::judgeLimit);
        session.handshake(request);
        return session;
    }

    // 벽 안 — 사이드카는 대화의 컨테이너 안에서 돈다. 환경은 이 프로세스의 것을 이어주지 않고 필요한 이름만 새로 짓는다.
    private OrchestratorSession openInWall(OpenRequest request, ClaudeLease lease, String slot) {
        AtomicReference<OrchestratorSession> opened = new AtomicReference<>();
        Supplier<String> record = () -> opened.get() != null ? opened.get().orchestratorSessionId()
                : request.orchestratorSessionId().orElse(null);
        Optional<SessionProcessLauncher> inside = wallLauncher(request, lease, record);
        if (inside.isEmpty()) {
            request.credentials().release(lease, LeaseOutcome.DONE);
            throw new IllegalStateException("claude runs only inside the sandbox wall, and this conversation has none");
        }
        ProcessSpec spec = new ProcessSpec(IN_WALL_COMMAND, wallEnvironment(lease, slot), null);
        SessionProcess process;
        try {
            process = inside.get().start(spec);
        } catch (IOException e) {
            request.credentials().release(lease, LeaseOutcome.DONE);
            throw new IllegalStateException("사이드카를 띄우지 못했다", e);
        }
        ClaudeSession session = new ClaudeSession(process, settingsFor(request).withWorkDir(Path.of("/work")),
                currentSettings().model(), request.credentials(), lease, clock, this::judgeLimit);
        opened.set(session);
        session.handshake(request);
        return session;
    }

    private Optional<SessionProcessLauncher> wallLauncher(OpenRequest request, ClaudeLease lease, Supplier<String> record) {
        Workspace workspace = request.workspace();
        if (workspace == null || !workspace.isAvailable()) {
            return Optional.empty();
        }
        Path dir = lease instanceof ClaudeLease.ConfigDir configDir ? configDir.dir() : null;
        return workspace.executor().orchestratorLauncher(workspace.userId(), request.sessionId(),
                dir == null ? new BareHome(ClaudeHome.CONTAINER_DIR) : new ClaudeHome(dir, record));
    }

    /** 컨테이너 안의 환경 전부 — 계정의 설정 디렉토리·토큰과 사이드카의 소켓·작업 디렉토리뿐이다. */
    static Map<String, String> wallEnvironment(ClaudeLease lease, String slot) {
        Map<String, String> env = new HashMap<>();
        env.put("CLAUDE_CONFIG_DIR", ClaudeHome.CONTAINER_DIR);
        // The sidecar chmods the socket's directory to 0700 — it must be one it creates as the container's user, never /tmp
        // itself, which is root's in the wall and refuses the chmod (#11807).
        env.put("QUVI_SIDECAR_SOCKET", IN_WALL_SOCKET_DIR + "/" + slot + ".sock");
        env.put("QUVI_SIDECAR_CWD", "/work");
        if (lease instanceof ClaudeLease.ConfigDir dir && dir.token() != null) {
            env.put("CLAUDE_CODE_OAUTH_TOKEN", dir.token());
        } else if (lease instanceof ClaudeLease.LongLivedToken token) {
            env.put("CLAUDE_CODE_OAUTH_TOKEN", token.token());
        }
        return env;
    }

    /**
     * Claude 가 한 말에서 장애를 가려낸다 — 한도·과부하·인증의 판정은 이 메서드 한 곳이다.
     *
     * @param text      Claude 가 한 말. 없으면 null
     * @param apiStatus 결과가 알려 준 HTTP 상태. 모르면 null
     */
    Optional<ClaudeLimitJudge.Judgement> judgeLimit(String text, Integer apiStatus) {
        return ClaudeLimitJudge.judge(text, apiStatus, clock.instant());
    }

    /** 사이드카가 보는 환경 전부. */
    Map<String, String> environmentFor(ClaudeLease lease, String slot) {
        return environmentFor(lease, slot, currentSettings());
    }

    private Map<String, String> environmentFor(ClaudeLease lease, String slot, ClaudeSettings current) {
        Map<String, String> env = new HashMap<>();
        for (String name : current.passEnv()) {
            String value = environment.apply(name);
            if (value != null) {
                env.put(name, value);
            }
        }
        env.put("QUVI_SIDECAR_SOCKET", current.stateDir().resolve(slot + ".sock").toString());
        if (current.workDir() != null) {
            env.put("QUVI_SIDECAR_CWD", current.workDir().toString());
        }
        if (lease instanceof ClaudeLease.ConfigDir dir) {
            env.put("CLAUDE_CONFIG_DIR", dir.dir().toString());
            if (dir.token() != null) {
                env.put("CLAUDE_CODE_OAUTH_TOKEN", dir.token());
            }
        } else if (lease instanceof ClaudeLease.LongLivedToken token) {
            env.put("CLAUDE_CODE_OAUTH_TOKEN", token.token());
        }
        return env;
    }

    // 소켓 경로는 길이 한도가 있고(108바이트) 대화 id 가 파일 이름이 되어서는 안 된다 — 해시로 가른다.
    static String slot(String sessionId) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(sessionId.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private void prepareStateDir(ClaudeSettings current) throws IOException {
        Path dir = current.stateDir();
        try {
            Files.createDirectories(dir, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        } catch (UnsupportedOperationException e) {
            Files.createDirectories(dir);
        }
    }
}
