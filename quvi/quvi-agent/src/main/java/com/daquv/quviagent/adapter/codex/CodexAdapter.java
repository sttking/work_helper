package com.daquv.quviagent.adapter.codex;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.concurrent.atomic.AtomicReference;
import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.function.Function;

import com.daquv.quviagent.adapter.Capabilities;
import com.daquv.quviagent.adapter.Lease;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.LeaseOutcome;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.OrchestratorAdapter;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.process.LocalSessionProcess;
import com.daquv.quviagent.adapter.process.ProcessSpec;
import com.daquv.quviagent.adapter.process.SessionProcess;
import com.daquv.quviagent.adapter.process.SessionProcessLauncher;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * {@code codex} 어댑터 — {@code codex app-server} 에 줄 단위 JSON-RPC 로 직접 붙는다(사이드카 없음). 도구는 릴레이 하나만 만난다:
 * app-server 가 받는 것은 릴레이의 고정 주소와 그 턴의 토큰뿐이고, 사람의 quvi 토큰과 LLM 키는 가지 않는다. Codex 자신의
 * 승인·샌드박스는 끈다({@code approvalPolicy: never}, {@code externalSandbox}) — 쓰기 확인은 릴레이의 {@code confirmation} 뿐이다.
 * 자신의 셸·파일 수정·서브에이전트는 컨테이너 벽 안에서만 켠다.
 *
 * <p>계약: app-server 의 환경은 {@link CodexSettings#passEnv()} 의 이름과 임대({@code CODEX_HOME})뿐이다 — 이 프로세스의 환경은
 * 이어주지 않는다. 대화는 임대에 고정되어, 이어 열 때 같은 임대(같은 Codex 홈)를 줘야 thread 기록이 이어진다. 켜는 조건은 이 클래스가
 * 정하지 않는다.
 */
public final class CodexAdapter implements OrchestratorAdapter {

    public static final String ID = "codex";

    // 서브에이전트는 벽 안에서 켜져 있다(AGH-I30). 도구 호출 하나만 끊기·백그라운드 작업·모델 즉시 전환은 옮기지 않는다.
    private static final Capabilities CAPABILITIES = new Capabilities(true, true, true, false,
            true, false, true, true, false, false, null);

    private final Supplier<CodexSettings> settingsSource;
    // null 이면 벽 안에서만 연다 — 대화의 작업 공간 실행기가 오케스트레이터의 컨테이너에서 app-server 를 띄운다(AGH-I30).
    private final SessionProcessLauncher launcher;
    private final Function<String, String> environment;
    // 사람·Universe → 그 사람에게 그림 첨부가 열렸는가(하한선과 배포 설정).
    private final BiPredicate<String, Long> imageAttachments;

    public CodexAdapter(CodexSettings settings) {
        this(settings, LocalSessionProcess.launcher(), System::getenv);
    }

    /** 컨테이너 벽 안에서만 일하는 어댑터 — 벽이 없는 대화(샌드박스 단계 none)에서는 열리지 않는다. */
    public static CodexAdapter inWall(CodexSettings settings) {
        return new CodexAdapter((settings == null ? CodexSettings.DEFAULT : settings).inWall(), null, name -> null);
    }

    /** 컨테이너 벽 안에서만 일하는 어댑터 — 세션을 열 때마다 최신 설정을 읽는다. */
    public static CodexAdapter inWall(Supplier<CodexSettings> settingsSource) {
        Supplier<CodexSettings> effective = settingsSource == null
                ? () -> CodexSettings.DEFAULT.inWall()
                : () -> {
                    CodexSettings current = settingsSource.get();
                    return (current == null ? CodexSettings.DEFAULT : current).inWall();
                };
        return new CodexAdapter(effective, null, name -> null);
    }

    /**
     * @param launcher    app-server 를 띄우는 곳 — 로컬 프로세스, 또는 샌드박스 단계 1 의 컨테이너 안
     * @param environment 이 프로세스의 환경변수를 읽는 곳 — {@link CodexSettings#passEnv()} 의 이름만 읽는다
     */
    public CodexAdapter(CodexSettings settings, SessionProcessLauncher launcher, Function<String, String> environment) {
        this(() -> settings == null ? CodexSettings.DEFAULT : settings, launcher, environment);
    }

    public CodexAdapter(Supplier<CodexSettings> settingsSource, SessionProcessLauncher launcher,
                        Function<String, String> environment) {
        this(settingsSource, launcher, environment, (person, universeId) -> false);
    }

    private CodexAdapter(Supplier<CodexSettings> settingsSource, SessionProcessLauncher launcher,
                         Function<String, String> environment, BiPredicate<String, Long> imageAttachments) {
        this.settingsSource = settingsSource == null ? () -> CodexSettings.DEFAULT : settingsSource;
        this.launcher = launcher;
        this.environment = environment;
        this.imageAttachments = imageAttachments;
    }

    public CodexAdapter withImageAttachments(BiPredicate<String, Long> imageAttachments) {
        return new CodexAdapter(settingsSource, launcher, environment, imageAttachments);
    }

    // 벽 안의 Codex 는 view_image 로 첨부를 연다 — 자체 루프처럼 모델에 물어볼 것이 없다.
    @Override
    public boolean takesImages(String person, Long universeId) {
        return imageAttachments.test(person, universeId);
    }

    private CodexSettings currentSettings() {
        CodexSettings current = settingsSource.get();
        return current == null ? CodexSettings.DEFAULT : current;
    }

    // 대화가 고른 모델·effort 가 배포의 설정을 갈음한다.
    private CodexSettings settingsFor(OpenRequest request) {
        CodexSettings current = currentSettings();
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
            throw new IllegalArgumentException("codex 어댑터는 릴레이의 주소가 있어야 연다");
        }
        Lease lease = request.credentials().acquire(request.owner(), request.sessionId(),
                request.orchestratorSessionId().orElse(null));
        if (!(lease instanceof CodexLease codexLease)) {
            throw new IllegalArgumentException("codex 어댑터는 Codex 자격(홈 디렉토리)의 임대가 필요하다");
        }
        if (launcher == null) {
            return openInWall(request, codexLease);
        }
        CodexSettings current = settingsFor(request);
        ProcessSpec spec = new ProcessSpec(commandOf(current), environmentFor(codexLease, current), current.workDir());
        CodexSession session = new CodexSession(() -> start(spec), current, request.credentials(), lease, this::judgeLimit);
        try {
            session.handshake(request);
        } catch (RuntimeException e) {
            session.close();
            throw e;
        }
        return session;
    }

    // 벽 안 — app-server 는 대화의 컨테이너 안에서 돈다. 환경은 Codex 홈 하나뿐이다.
    private OrchestratorSession openInWall(OpenRequest request, CodexLease lease) {
        AtomicReference<OrchestratorSession> opened = new AtomicReference<>();
        Supplier<String> thread = () -> opened.get() != null && opened.get().orchestratorSessionId() != null
                ? opened.get().orchestratorSessionId() : request.orchestratorSessionId().orElse(null);
        Workspace workspace = request.workspace();
        Optional<SessionProcessLauncher> inside = workspace == null || !workspace.isAvailable() ? Optional.empty()
                : workspace.executor().orchestratorLauncher(workspace.userId(), request.sessionId(),
                        new CodexHome(lease.home(), thread));
        if (inside.isEmpty()) {
            request.credentials().release(lease, LeaseOutcome.DONE);
            throw new IllegalStateException("codex runs only inside the sandbox wall, and this conversation has none");
        }
        CodexSettings current = settingsFor(request);
        ProcessSpec spec = new ProcessSpec(commandOf(current), Map.of("CODEX_HOME", CodexHome.CONTAINER_DIR), null);
        CodexSession session = new CodexSession(() -> inside.get().start(spec), current, request.credentials(), lease,
                this::judgeLimit);
        opened.set(session);
        try {
            session.handshake(request);
        } catch (RuntimeException e) {
            session.close();
            throw e;
        }
        return session;
    }

    private static List<String> commandOf(CodexSettings current) {
        if (current.workDir() == null) {
            return current.command();
        }
        List<String> command = new ArrayList<>(current.command());
        command.addAll(CodexConfig.trusting(current.workDir()));
        return command;
    }

    private SessionProcess start(ProcessSpec spec) throws IOException {
        return launcher.start(spec);
    }

    /**
     * Codex 가 턴을 실패로 끝내며 준 오류에서 장애를 가려낸다 — 한도·과부하·인증의 판정은 이 메서드 한 곳이다.
     *
     * @param errorInfo 턴 오류의 {@code codexErrorInfo}. 없으면 null
     * @param resetAt   한도가 풀리는 때를 알면 그것. 모르면 null
     */
    Optional<CodexLimitJudge.Judgement> judgeLimit(JsonNode errorInfo, Instant resetAt) {
        return CodexLimitJudge.judge(errorInfo, resetAt);
    }

    /** app-server 가 보는 환경 전부. */
    Map<String, String> environmentFor(CodexLease lease) {
        return environmentFor(lease, currentSettings());
    }

    private Map<String, String> environmentFor(CodexLease lease, CodexSettings current) {
        Map<String, String> env = new HashMap<>();
        for (String name : current.passEnv()) {
            String value = environment.apply(name);
            if (value != null) {
                env.put(name, value);
            }
        }
        env.put("CODEX_HOME", lease.home().toString());
        return env;
    }
}
