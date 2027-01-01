package com.daquv.quviagent.sandbox;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.process.LocalSessionProcess;
import com.daquv.quviagent.adapter.process.ProcessEnd;
import com.daquv.quviagent.adapter.process.ProcessSpec;
import com.daquv.quviagent.adapter.process.SessionProcess;
import com.daquv.quviagent.adapter.process.SessionProcessLauncher;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.LeaseService;
import com.daquv.quviagent.workspace.Workspace;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 단계 1 — 대화마다 컨테이너 하나와 볼륨 하나. 볼륨은 docker 의 이름 있는 볼륨이고 컨테이너는 그것만 마운트한다. 작업 공간의 파일은
 * 호스트 경로가 아니라 tar 스트림으로 볼륨에 들고 난다({@link WorkspaceSync}) — 그래서 docker 는 이 JVM 과 다른 박스에 있어도 된다.
 * 첫 호출이 컨테이너를 만들고, 다음 호출이 다시 쓴다. 유휴로 멈춘 컨테이너는 다음 호출이 다시 띄운다. 이미지가 낡은 컨테이너는
 * 바꾸되 볼륨은 그대로다. 대화가 지워지면 둘 다 지운다.
 *
 * <p>계약: 컨테이너의 존재는 docker 가, 누구의 것이고 언제 마지막으로 쓰였는지는 {@link SandboxRecords}(DB)가 말한다. 공유가 아닌
 * 배포에서 다른 인스턴스의 컨테이너는 쓰지도 지우지도 않는다 — 그 인스턴스의 docker 에 있다. docker 에 닿지 못하면
 * {@link SandboxUnavailableException} 이고 그 글에는 주소·경로·docker 의 말이 없다.
 */
public final class ContainerExecutor implements Executor {

    private static final Logger log = LoggerFactory.getLogger(ContainerExecutor.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Duration DOCKER_TIMEOUT = Duration.ofSeconds(60);
    // docker run 은 이미지가 없으면 내려받는다 — 그 시간을 준다.
    private static final Duration CREATE_TIMEOUT = Duration.ofMinutes(10);
    // 컨테이너를 바꾸는 동안 쥐는 lease — 멈추고 지우는 docker 호출들의 제한을 합친 것보다 길다. 쥔 채 죽은 인스턴스는 이만큼 뒤에 비킨다.
    private static final long CHANGE_LEASE_SECONDS = 240;
    private static final Duration CHANGE_WAIT = Duration.ofSeconds(90);
    // 턴은 컨테이너를 쓰기 시작한 조금 뒤에야 DB 에 선다 — 그 사이는 다른 인스턴스가 방금 쓴 것으로 알아본다. 기다려 볼 수 있는 일은 짧게
    // 기다리고, 지우는 일은 넉넉히 미룬다.
    private static final Duration TURN_APPEARS = Duration.ofSeconds(20);
    private static final Duration DISCARD_AFTER = Duration.ofMinutes(3);
    // 컨테이너 안의 timeout 이 먼저 끝내도록 바깥은 더 기다린다.
    private static final Duration KILL_GRACE = Duration.ofSeconds(15);
    // 로그인 디렉토리에서 오가는 파일 하나의 상한과, 돌아오는 파일의 개수 상한.
    private static final long LOGIN_FILE_CAP = 8L * 1024 * 1024;
    private static final int LOGIN_BACK_MAX = 256;
    private static final int LEFT_TAIL_BYTES = 4_000;
    private static final Pattern NOT_THERE = Pattern.compile("no such (container|volume|object)", Pattern.CASE_INSENSITIVE);
    private static final Pattern EXITED = Pattern.compile("exited (\\d{1,3})");

    // 프로필의 이미지에 명령이 있는지는 컨테이너가 떠야 안다 — 턴의 프롬프트는 그 전에 지어지므로 모델이 확인하게 한다. ssh 로 보면 이미지의
    // OpenSSH 를 quring 의 것으로 잘못 안다.
    private static final String PROFILE_REMOTE_PROMPT = "This conversation uses a sandbox profile, and a profile's image has these "
            + "`ssh`, `scp` and `secret` commands only if it was built with them. Before you first use one, run `command -v secret`: if it "
            + "finds nothing, the remote servers cannot be used with this profile — do not try `ssh` or `scp` (a real OpenSSH in the "
            + "image reaches no server), and tell the person that this profile's image does not have the commands.";

    private final Workspace files;
    private final Docker docker;
    private final WorkspaceSync sync;
    private final VolumeFiles volume;
    private final SandboxSettings settings;
    private final SandboxProfileSource profiles;
    private final SandboxRecords records;
    private final AgentInstance self;
    private final Clock clock;
    private final Map<String, Object> locks = new ConcurrentHashMap<>();
    // 자기 도구를 쓰는 오케스트레이터의 로그인 디렉토리 — 대화마다 마지막으로 통로를 연 것. 턴 끝의 동기화가 읽는다.
    private final Map<String, OrchestratorHome> homes = new ConcurrentHashMap<>();
    // 대화마다 로그인 디렉토리의 파일 이름 → 통로를 열 때 또는 마지막으로 꺼냈을 때의 표지. 같은 계정의 다른 대화가 그 사이 갱신한 로그인을 이
    // 컨테이너가 손대지 않은 옛 파일로 덮지 않게, 표지가 달라진 것만 꺼낸다.
    private final Map<String, Map<String, String>> loginSeen = new ConcurrentHashMap<>();
    // 이 인스턴스에서 지금 컨테이너 안에 일이 돌고 있는 대화 — 유휴 정지가 이 일을 끊지 않게.
    private final Map<String, AtomicInteger> busy = new ConcurrentHashMap<>();
    // 백그라운드 작업이 돌아 바꾸기를 미룬 대화 → 그 옛 컨테이너의 이미지와 배치. 작업이 끝난 뒤 열린 세션을 다시 열게 하는 데 쓴다.
    private final Map<String, String> putOff = new ConcurrentHashMap<>();
    private volatile Predicate<String> held = id -> false;
    private volatile Consumer<String> emptied = id -> { };
    // 없으면(인스턴스 협조를 끈 실행) 다른 인스턴스도 없다.
    private volatile LeaseService leases;

    /** docker 를 나눠 쓰는 인스턴스끼리 한 대화의 컨테이너를 한 번에 하나만 바꾸게 할 lease 를 정한다. */
    public void leases(LeaseService service) {
        this.leases = service;
    }

    // 이 인스턴스가 쓰임을 마지막으로 적은 때 — 행의 시각이 이보다 뒤면 다른 인스턴스가 썼다.
    private final Map<String, Instant> usedHere = new ConcurrentHashMap<>();
    // 대화의 PC 경유 토큰 — 컨테이너가 만들어질 때 환경에 실린다. 시험과 PC 경유 길이 없는 배포에서는 늘 빈 값이다.
    private volatile Function<String, String> netToken = id -> "";

    /** 컨테이너에 걸 PC 경유 토큰을 대화마다 만드는 함수를 정한다. */
    public void netTokens(Function<String, String> tokens) {
        this.netToken = tokens;
    }

    // 대화의 원격 호출 값(컨테이너가 만들어질 때 환경에 실린다)과 그 턴의 원격 서버(명령마다 스크립트 앞에 실린다). 문이 없는 배포에서는 쓰지 않는다.
    private volatile Function<String, String> remoteToken = id -> "";
    private volatile Function<String, String> remoteDirs = id -> null;
    private volatile BiFunction<String, String, String> remotePrompt = (owner, id) -> null;

    /** 원격 호출의 값과 대화의 원격 서버({@code [{alias, host, dir}]} 의 JSON, 없으면 null)를 대화마다 주는 함수를 정한다. */
    public void remoteCalls(Function<String, String> tokens, Function<String, String> dirs) {
        this.remoteToken = tokens;
        this.remoteDirs = dirs;
    }

    /** 대화를 만든 사람과 대화로 시스템 프롬프트의 원격 서버 구획(없으면 null)을 짓는 함수를 정한다. */
    public void remoteDirsPrompt(BiFunction<String, String, String> prompt) {
        this.remotePrompt = prompt;
    }

    @Override
    public String remoteDirsPrompt(String ownerId, String sessionId) {
        String prompt = settings.remoteDoorReady() ? remotePrompt.apply(ownerId, sessionId) : null;
        // 오케스트레이터의 컨테이너는 프로필을 골라도 제 이미지로 뜨고, 그 이미지에는 명령이 있다.
        if (prompt == null || homes.containsKey(sessionId) || profiles.profileOf(sessionId).isEmpty()) {
            return prompt;
        }
        return prompt + " " + PROFILE_REMOTE_PROMPT;
    }

    public ContainerExecutor(Workspace files, Docker docker, SandboxSettings settings, SandboxProfileSource profiles,
                             SandboxRecords records, AgentInstance self, Clock clock) {
        this(files, docker, new DockerVolumeFiles(docker, settings), settings, profiles, records, self, clock);
    }

    public ContainerExecutor(Workspace files, Docker docker, SandboxSettings settings, SandboxRecords records,
                             AgentInstance self, Clock clock) {
        this(files, docker, settings, SandboxProfileSource.NONE, records, self, clock);
    }

    ContainerExecutor(Workspace files, Docker docker, VolumeFiles volumeFiles, SandboxSettings settings,
                      SandboxRecords records, AgentInstance self, Clock clock) {
        this(files, docker, volumeFiles, settings, SandboxProfileSource.NONE, records, self, clock);
    }

    ContainerExecutor(Workspace files, Docker docker, VolumeFiles volumeFiles, SandboxSettings settings,
                      SandboxProfileSource profiles, SandboxRecords records, AgentInstance self, Clock clock) {
        this.profiles = profiles;
        this.files = files;
        this.docker = docker;
        this.sync = new WorkspaceSync(files, volumeFiles);
        this.volume = volumeFiles;
        this.settings = settings;
        this.records = records;
        this.self = self;
        this.clock = clock;
    }

    @Override
    public SandboxTier tier() {
        return SandboxTier.TIER_1;
    }

    @Override
    public String shell() {
        return SHELL_PROCESS;
    }

    @Override
    public boolean codeExecution() {
        return true;
    }

    @Override
    public ExecResult run(ExecRequest request) throws IOException {
        String name = ensureRunning(request.userId(), request.sessionId());
        List<NotBrought> notes = new ArrayList<>();
        pushFiles(request.userId(), request.sessionId(), name, notes);
        Duration requested = request.limits().timeout();
        boolean unlimited = requested == null || requested.isZero() || requested.isNegative();
        long seconds = unlimited ? 0 : Math.max(1, requested.toSeconds());
        int cap = request.limits().maxOutputChars();
        String execId = UUID.randomUUID().toString();
        DockerResult result;
        enter(request.sessionId());
        try {
            String script = settings.remoteDoorReady()
                    ? ContainerArgs.remoteDirsLine(remoteDirs.apply(request.sessionId())) + request.script() : request.script();
            result = docker.exec(ContainerArgs.execScript(name, execId, seconds), script,
                    unlimited ? Duration.ZERO : Duration.ofSeconds(seconds).plus(KILL_GRACE), cap);
        } catch (IOException e) {
            if (Thread.currentThread().isInterrupted()) {
                killInside(name, execId);
            }
            throw unavailable("docker exec failed", e);
        } finally {
            leave(request.sessionId());
        }
        if (!endedInside(result)) {
            // docker 의 말은 로그에도 싣지 않는다 — 다른 박스의 이름이나 주소가 들어 있을 수 있다.
            throw unavailable("docker was lost while a command ran",
                    new IOException(result.timedOut() ? "no answer" : "docker exit " + result.exitCode()));
        }
        pullFiles(request.userId(), request.sessionId(), name, notes);
        ExecResult done = toResult(result, cap, seconds);
        if (notes.isEmpty()) {
            return done;
        }
        // 꺼내지 못한 파일은 모델이 알아야 한다 — 출력의 끝에 한 줄씩 붙인다(출력 한도 밖의 짧은 글).
        StringBuilder out = new StringBuilder(done.output());
        if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') out.append('\n');
        notes.stream().map(NotBrought::note).distinct().forEach(n -> out.append(n).append('\n'));
        return new ExecResult(out.toString(), done.exitCode(), done.outputChars(), done.truncated());
    }

    @Override
    public Optional<SandboxFile> readFile(String userId, String sessionId, String path, long maxBytes) throws IOException {
        String name = ensureRunning(userId, sessionId);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DockerResult r;
        enter(sessionId);
        try {
            r = docker.stream(ContainerArgs.execRead(name, path, maxBytes), InputStream.nullInputStream(), out, DOCKER_TIMEOUT);
        } catch (IOException e) {
            throw unavailable("reading a file failed", e);
        } finally {
            leave(sessionId);
        }
        if (r.exitCode() == ContainerArgs.NO_FILE) {
            return Optional.empty();
        }
        byte[] all = out.toByteArray();
        int cut = 0;
        while (cut < all.length && all[cut] != '\n') {
            cut++;
        }
        if (!r.ok() || cut == all.length) {
            log.warn("[sandbox] {} 의 파일을 읽지 못했다: {}", sessionId, r.output());
            throw new SandboxUnavailableException("the sandbox did not give the file");
        }
        long size = Long.parseLong(new String(all, 0, cut, StandardCharsets.US_ASCII).strip());
        return Optional.of(new SandboxFile(size, size > maxBytes ? null : Arrays.copyOfRange(all, cut + 1, all.length)));
    }

    @Override
    public void leave(String ownerId, String sessionId, String commandId, String script) throws IOException {
        String name = ensureRunning(ownerId, sessionId);
        pushFiles(ownerId, sessionId, name, new ArrayList<>());
        String whole = settings.remoteDoorReady()
                ? ContainerArgs.remoteDirsLine(remoteDirs.apply(sessionId)) + script : script;
        DockerResult started;
        try {
            started = docker.exec(ContainerArgs.leaveScript(name, commandId), whole, DOCKER_TIMEOUT, 1_000);
        } catch (IOException e) {
            throw unavailable("leaving a command failed", e);
        }
        if (!started.ok()) {
            log.warn("[sandbox] {} 에 명령을 띄워 두지 못했다: {}", sessionId, started.errors());
            throw new SandboxUnavailableException("the command could not be started");
        }
    }

    @Override
    public LeftCommand left(String ownerId, String sessionId, String commandId) throws IOException {
        // 멈춘 컨테이너도 다시 띄워 읽는다 — 멈추기 전에 끝난 명령의 종료 코드가 볼륨에 있다.
        String name = ensureRunning(ownerId, sessionId);
        DockerResult seen;
        try {
            seen = docker.run(ContainerArgs.leftScript(name, commandId, LEFT_TAIL_BYTES), DOCKER_TIMEOUT);
        } catch (IOException e) {
            throw unavailable("reading a left command failed", e);
        }
        if (!seen.ok()) {
            log.warn("[sandbox] {} 에 띄워 둔 명령을 읽지 못했다: {}", sessionId, seen.output());
            throw new SandboxUnavailableException("the sandbox did not say how the command stands");
        }
        int cut = seen.output().indexOf('\n');
        String state = (cut < 0 ? seen.output() : seen.output().substring(0, cut)).strip();
        String tail = cut < 0 ? "" : seen.output().substring(cut + 1);
        if ("running".equals(state)) {
            files.used(ownerId, sessionId);
            return new LeftCommand(LeftCommand.State.RUNNING, null, tail);
        }
        List<NotBrought> notes = new ArrayList<>();
        pullFiles(ownerId, sessionId, name, notes);
        for (NotBrought left : notes) {
            tail += (tail.isEmpty() || tail.endsWith("\n") ? "" : "\n") + left.note() + "\n";
        }
        Matcher exited = EXITED.matcher(state);
        return exited.matches() ? new LeftCommand(LeftCommand.State.EXITED, Integer.valueOf(exited.group(1)), tail)
                : new LeftCommand(LeftCommand.State.GONE, null, tail);
    }

    @Override
    public boolean endLeft(String sessionId, String commandId) {
        try {
            Optional<SandboxRecord> record = records.find(sessionId);
            if (record.isEmpty() || record.get().state() != SandboxRecord.State.RUNNING) {
                return true;
            }
            if (!mine(record.get())) {
                return false;
            }
            String name = record.get().containerName();
            DockerResult r = docker.run(ContainerArgs.killScript(name, commandId), DOCKER_TIMEOUT);
            // 행은 RUNNING 인데 컨테이너가 이미 멈췄거나 없을 수 있다 — 그러면 명령도 없다.
            if (r.ok() || inspect(name).filter(Found::running).isEmpty()) {
                return true;
            }
            log.warn("[sandbox] {} 에 띄워 둔 명령을 끝내지 못했다: {}", sessionId, r.output());
        } catch (IOException | RuntimeException e) {
            log.warn("[sandbox] {} 에 띄워 둔 명령을 끝내지 못했다: {}", sessionId, e.toString());
        }
        return false;
    }

    @Override
    public String leftOutput(String commandId) {
        return ContainerArgs.leftDir(commandId) + "/output";
    }

    @Override
    public boolean reaches(String sessionId) {
        return records.find(sessionId).map(this::mine).orElse(true);
    }

    @Override
    public void holdWhile(Predicate<String> held) {
        this.held = held;
    }

    @Override
    public void whenEmptied(Consumer<String> emptied) {
        this.emptied = emptied;
    }

    private void tellEmptied(String sessionId) {
        try {
            emptied.accept(sessionId);
        } catch (RuntimeException e) {
            // 듣는 쪽이 실패해도 샌드박스는 떴다 — 부른 일은 그대로 한다.
            log.warn("[sandbox] {} 가 다시 뜬 것을 알리지 못했다: {}", sessionId, e.toString());
        }
    }

    // 사람의 중지·턴 취소는 docker 클라이언트만 끊는다 — 안의 명령은 스스로 끝날 때까지, 제한이 없으면 끝없이 돈다.
    private void killInside(String name, String execId) {
        // interrupt 표시가 선 채로는 docker 를 기다릴 수 없다 — 내렸다가 되돌린다.
        Thread.interrupted();
        try {
            DockerResult r = docker.run(ContainerArgs.killScript(name, execId), DOCKER_TIMEOUT);
            if (!r.ok()) {
                log.warn("[sandbox] 멈춘 명령을 컨테이너 안에서 끝내지 못했다: {}", r.output());
            }
        } catch (IOException e) {
            log.warn("[sandbox] 멈춘 명령을 컨테이너 안에서 끝내지 못했다: {}", e.toString());
        } finally {
            Thread.currentThread().interrupt();
        }
    }

    // 일하기 전에 작업 공간의 바뀐 파일을 볼륨에 넣는다 — 못 넣으면 오래된 파일 위에서 돌리지 않고 쓸 수 없다고 한다.
    private void pushFiles(String userId, String sessionId, String name, List<NotBrought> notes) throws IOException {
        pushFiles(userId, sessionId, name, notes, false);
    }

    private void pushFiles(String userId, String sessionId, String name, List<NotBrought> notes, boolean uploadsOnly)
            throws IOException {
        try {
            sync.push(userId, sessionId, name, ContainerArgs.name(sessionId), user(files.directory(userId, sessionId)),
                    notes, uploadsOnly);
        } catch (SandboxUnavailableException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw unavailable("sending the workspace files failed", e);
        }
    }

    // 일이 끝난 뒤 outputs/ 를 꺼낸다 — 일은 이미 돌았으니 못 꺼내도 출력은 돌려주고 그 사실을 적는다.
    private void pullFiles(String userId, String sessionId, String name, List<NotBrought> notes) {
        try {
            sync.pull(userId, sessionId, name, notes);
        } catch (IOException | RuntimeException e) {
            log.warn("[sandbox] {} 의 outputs/ 를 꺼내지 못했다: {}", sessionId, e.toString());
            notes.add(NotBrought.unavailable());
        }
    }

    private static SandboxUnavailableException unavailable(String why, Throwable cause) {
        log.warn("[sandbox] {}: {}", why, cause.toString());
        return new SandboxUnavailableException("the sandbox is not available right now", cause);
    }

    // 명령이 제 셸까지 신호로 끝내면(pkill bash, 메모리 부족) 표시를 남기지 못한다 — 그 코드(128+신호)는 docker 클라이언트가 스스로 내지 않는다.
    private static boolean endedInside(DockerResult r) {
        return r.errors().contains(ContainerArgs.ENDED) || !r.timedOut() && r.exitCode() > 128 && r.exitCode() <= 128 + 64;
    }

    private static ExecResult toResult(DockerResult r, int cap, long seconds) {
        String abort = null;
        int status = r.exitCode();
        if (r.timedOut() || status == 124) {
            abort = "bash: timed out after " + seconds + " seconds";
            status = 124;
        } else if (status < 0) {
            abort = "bash: the command could not be run";
            status = 1;
        }
        long full = r.outputChars() + (abort == null ? 0 : abort.length() + 1);
        String head = r.output();
        if (r.outputChars() <= cap) {
            StringBuilder out = new StringBuilder(head);
            if (abort != null) {
                if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') out.append('\n');
                out.append(abort).append('\n');
            }
            return new ExecResult(out.toString(), status, out.length(), false);
        }
        int keep = Math.min(cap, head.length());
        if (keep > 0 && Character.isHighSurrogate(head.charAt(keep - 1))) keep--;
        StringBuilder out = new StringBuilder(head.substring(0, keep));
        if (keep > 0 && out.charAt(keep - 1) != '\n') out.append('\n');
        out.append("[output cut at ").append(keep).append(" of ").append(full)
                .append(" characters — narrow it with grep, head, tail or sed -n 'A,Bp']\n");
        if (abort != null) out.append(abort).append('\n');
        return new ExecResult(out.toString(), status, full, true);
    }

    @Override
    public Optional<SessionProcessLauncher> launcher(String userId, String sessionId) {
        return Optional.of(spec -> {
            String name = ensureRunning(userId, sessionId);
            pushFiles(userId, sessionId, name, new ArrayList<>());
            // 컨테이너 안의 작업 디렉토리는 늘 작업 공간의 마운트다 — spec.workDir 은 호스트의 경로라 컨테이너에서는 뜻이 없다.
            List<String> command = new ArrayList<>();
            command.add(settings.docker());
            command.addAll(ContainerArgs.execChannel(name, spec.env(), spec.command()));
            Map<String, String> clientEnv = new LinkedHashMap<>(docker.clientEnv());
            clientEnv.putAll(spec.env());
            SessionProcess channel = LocalSessionProcess.start(new ProcessSpec(command, clientEnv, null));
            enter(sessionId);
            // 통로가 끝나면 그 안에서 쓴 outputs/ 를 작업 공간으로 꺼낸다.
            return new Tracked(channel, () -> {
                pullFiles(userId, sessionId, name, new ArrayList<>());
                leave(sessionId);
            });
        });
    }

    @Override
    public Optional<SessionProcessLauncher> orchestratorLauncher(String userId, String sessionId, OrchestratorHome home) {
        if (!settings.ownToolsReady()) {
            return Optional.empty();
        }
        String leaf = leafOf(home.containerDir());
        return Optional.of(spec -> {
            String name = ensureRunning(userId, sessionId, true);
            endOtherAccountsKeeper(sessionId, name, home);
            homes.put(sessionId, home);
            pushFiles(userId, sessionId, name, new ArrayList<>());
            carryLoginIn(userId, sessionId, name, home, leaf);
            List<String> command = new ArrayList<>();
            command.add(settings.docker());
            command.addAll(ContainerArgs.execChannel(name, spec.env(), spec.command()));
            Map<String, String> clientEnv = new LinkedHashMap<>(docker.clientEnv());
            clientEnv.putAll(spec.env());
            SessionProcess channel = LocalSessionProcess.start(new ProcessSpec(command, clientEnv, null));
            enter(sessionId);
            // 통로가 끝나면 outputs/ 가 작업 공간으로, 로그인 파일과 이 대화의 기록이 계정의 디렉토리로 돌아온다.
            return new Tracked(channel, () -> {
                pullFiles(userId, sessionId, name, new ArrayList<>());
                carryLoginBack(sessionId, name, home, leaf);
                leave(sessionId);
            });
        });
    }

    // 남은 프로세스는 뜰 때 받은 계정으로 계속 돈다 — 계정이 바뀐 대화가 거기 붙으면 기록만 새 계정의 것이다. 새 로그인 파일을 넣기 전에 끝낸다:
    // 옛 계정의 갱신이 새 계정의 자리에 적히지 않게. 계정이 그대로인지는 컨테이너에 적힌 것이 말한다 — 앞의 말은 다른 인스턴스가 받았을 수 있다.
    private void endOtherAccountsKeeper(String sessionId, String container, OrchestratorHome home) throws IOException {
        OrchestratorHome before = homes.get(sessionId);
        String keeper = home.keeper() == null && before != null ? before.keeper() : home.keeper();
        if (keeper == null) {
            return;
        }
        boolean known = before != null && !Objects.equals(before.hostDir(), home.hostDir());
        String mark = ContainerArgs.WORK_DIR + "/" + ContainerArgs.ORCHESTRATOR_DIR + "/account";
        DockerResult ended;
        try {
            ended = docker.run(ContainerArgs.endKeeper(container, keeper, mark, String.valueOf(home.hostDir()), known), DOCKER_TIMEOUT);
        } catch (IOException e) {
            throw unavailable("ending the orchestrator left on the account before failed", e);
        }
        if (!ended.ok()) {
            throw unavailable("ending the orchestrator left on the account before failed", new IOException(ended.output()));
        }
    }

    @Override
    public String orchestratorEnvironment(String sessionId) {
        if (!homes.containsKey(sessionId)) {
            return "";
        }
        String old = putOff.get(sessionId);
        if (old != null && hasBackgroundWork(sessionId)) {
            return old;
        }
        return ContainerArgs.layoutOfOwn(settings,
                SandboxEnvironment.of(settings, profiles.profileOf(sessionId).orElse(null)));
    }

    @Override
    public void prepareOrchestrator(String userId, String sessionId) {
        push(userId, sessionId, false);
    }

    @Override
    public void placeUploads(String userId, String sessionId) {
        push(userId, sessionId, true);
    }

    private void push(String userId, String sessionId, boolean uploadsOnly) {
        if (!homes.containsKey(sessionId)) {
            return;
        }
        try {
            String name = ContainerArgs.name(sessionId);
            Optional<Found> found = inspect(name);
            if (found.isEmpty() || !found.get().running() || !sessionId.equals(found.get().session())) {
                return;
            }
            pushFiles(userId, sessionId, name, new ArrayList<>(), uploadsOnly);
        } catch (IOException | RuntimeException e) {
            log.warn("[sandbox] {} 의 파일을 오케스트레이터의 컨테이너에 넣지 못했다 — 다음에 다시: {}", sessionId, e.toString());
        }
    }

    @Override
    public List<NotBrought> syncOrchestrator(String userId, String sessionId) {
        OrchestratorHome home = homes.get(sessionId);
        if (home == null) {
            return List.of();
        }
        List<NotBrought> notes = new ArrayList<>();
        try {
            String name = ContainerArgs.name(sessionId);
            // 컨테이너가 있고 돌 때만 — 지워졌거나 멈춘 컨테이너를 이 길로 되살리지 않는다.
            Optional<Found> found = inspect(name);
            if (found.isEmpty() || !found.get().running() || !sessionId.equals(found.get().session())) {
                return List.of();
            }
            pullFiles(userId, sessionId, name, notes);
            carryLoginBack(sessionId, name, home, leafOf(home.containerDir()));
        } catch (IOException | RuntimeException e) {
            log.warn("[sandbox] {} 의 오케스트레이터 동기화에 실패했다 — 다음에 다시: {}", sessionId, e.toString());
        }
        return notes;
    }

    // 컨테이너 안의 자리는 /work/.orchestrator/<한 칸> 뿐이다 — 다른 곳을 가리키는 경로는 만들지 않는다.
    private static String leafOf(String containerDir) {
        String prefix = ContainerArgs.WORK_DIR + "/" + ContainerArgs.ORCHESTRATOR_DIR + "/";
        if (containerDir == null || !containerDir.startsWith(prefix)
                || !containerDir.substring(prefix.length()).matches("[a-z0-9_-]+")) {
            throw new IllegalArgumentException("an orchestrator's directory is one name under " + prefix);
        }
        return containerDir.substring(prefix.length());
    }

    // 로그인 파일은 tar 로 들어간다 — 호스트 경로는 docker 에 가지 않는다(SBX-I12). 읽지 못하거나 큰 파일은 건너뛴다.
    private void carryLoginIn(String userId, String sessionId, String container, OrchestratorHome home, String leaf)
            throws IOException {
        if (home.hostDir() == null) {
            return;
        }
        Path root = home.hostDir().toAbsolutePath().normalize();
        List<VolumeFiles.Upload> uploads = new ArrayList<>();
        for (String relative : home.filesIn()) {
            Path file = root.resolve(relative).normalize();
            if (!safeName(relative) || !file.startsWith(root) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                continue;
            }
            long size = Files.size(file);
            if (size > LOGIN_FILE_CAP) {
                log.warn("[sandbox] 로그인 디렉토리의 파일 하나가 한도를 넘어 컨테이너에 넣지 않았다: {} 바이트", size);
                continue;
            }
            uploads.add(new VolumeFiles.Upload(ContainerArgs.ORCHESTRATOR_DIR + "/" + leaf + "/" + relative, file, size,
                    Files.getLastModifiedTime(file).toMillis()));
        }
        try {
            if (!uploads.isEmpty()) {
                volume.put(container, user(files.directory(userId, sessionId)), uploads, List.of());
            }
            loginSeen.put(sessionId, new ConcurrentHashMap<>(volume.listLogin(container, leaf).files()));
        } catch (SandboxUnavailableException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw unavailable("sending the orchestrator's login files failed", e);
        }
    }

    // 돌아오는 것은 모델의 코드가 쓸 수 있는 파일이다 — 이름은 home 이 정한 것만, .json 은 JSON 일 때만, 크기와 개수는 상한 안에서.
    private void carryLoginBack(String sessionId, String container, OrchestratorHome home, String leaf) {
        if (home.hostDir() == null) {
            return;
        }
        String prefix = ContainerArgs.ORCHESTRATOR_DIR + "/" + leaf + "/";
        Path root = home.hostDir().toAbsolutePath().normalize();
        try {
            Map<String, String> seen = loginSeen.computeIfAbsent(sessionId, id -> new ConcurrentHashMap<>());
            Map<String, String> now = volume.listLogin(container, leaf).files();
            List<String> want = new ArrayList<>();
            for (Map.Entry<String, String> entry : now.entrySet()) {
                String name = entry.getKey();
                if (name.startsWith(prefix) && VolumeFiles.sizeOf(entry.getValue()) > LOGIN_FILE_CAP) {
                    dropOutdated(home, root, name.substring(prefix.length()));
                    continue;
                }
                if (name.startsWith(prefix) && !entry.getValue().equals(seen.get(name))
                        && want.size() < LOGIN_BACK_MAX && safeName(name.substring(prefix.length()))
                        && home.takesBack(name.substring(prefix.length()))) {
                    want.add(name);
                }
            }
            volume.take(container, want, (name, size, content) -> {
                String relative = name.substring(prefix.length());
                byte[] bytes = content.readAllBytes();
                Path target = root.resolve(relative).normalize();
                if (!target.startsWith(root) || relative.endsWith(".json") && !isJson(bytes)) {
                    return;
                }
                if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)
                        && Arrays.equals(Files.readAllBytes(target), bytes)) {
                    seen.put(name, now.get(name));
                    return;
                }
                Files.createDirectories(target.getParent());
                Path temp = Files.createTempFile(target.getParent(), ".quring-back-", ".tmp");
                try {
                    Files.write(temp, bytes);
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE);
                } finally {
                    Files.deleteIfExists(temp);
                }
                seen.put(name, now.get(name));
            });
        } catch (IOException | RuntimeException e) {
            log.warn("[sandbox] 오케스트레이터의 로그인 파일을 꺼내지 못했다: {}", e.toString());
        }
    }

    // 한도를 넘게 자란 기록은 나오지 못한다. 전에 나온 짧은 판을 두면 다음에 열 때 그것이 들어가, 최근 턴이 빠진 채 이어진다.
    private static void dropOutdated(OrchestratorHome home, Path root, String relative) throws IOException {
        if (!relative.contains("/") || !safeName(relative) || !home.takesBack(relative)) {
            return;
        }
        Path kept = root.resolve(relative).normalize();
        if (kept.startsWith(root) && Files.isRegularFile(kept, LinkOption.NOFOLLOW_LINKS) && Files.size(kept) <= LOGIN_FILE_CAP) {
            Files.delete(kept);
            log.warn("[sandbox] 대화의 기록이 한도를 넘어 꺼내지 못했다 — 전에 꺼낸 판을 지운다: {}", kept.getFileName());
        }
    }

    private static boolean safeName(String relative) {
        return !relative.isEmpty() && !relative.startsWith("/") && !relative.contains("\\") && !relative.contains("\0")
                && Arrays.stream(relative.split("/", -1)).noneMatch(p -> p.isEmpty() || p.equals(".") || p.equals(".."));
    }

    private static boolean isJson(byte[] bytes) {
        try {
            JSON.readTree(bytes);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    @Override
    public void discard(String userId, String sessionId) {
        synchronized (lock(sessionId)) {
            Optional<SandboxRecord> record = records.find(sessionId);
            if (record.isPresent() && !mine(record.get())) {
                // 다른 인스턴스의 docker 에 있다 — 그쪽 정리가 대화의 행이 사라진 것을 보고 거둔다.
                log.info("[sandbox] {} 의 컨테이너는 다른 인스턴스({})에 있다 — 거기서 거둔다", sessionId,
                        record.get().instanceId());
                return;
            }
            if (record.isPresent() && (turnElsewhere(sessionId) || usedElsewhereWithin(record.get(), DISCARD_AFTER))) {
                log.info("[sandbox] {} 를 다른 인스턴스가 쓰고 있다 — 컨테이너는 그 일이 끝난 뒤 정리가 거둔다", sessionId);
                records.save(record.get().withState(SandboxRecord.State.DISCARDING, clock.instant(), null));
                return;
            }
            String name = record.map(SandboxRecord::containerName).orElse(ContainerArgs.name(sessionId));
            try (Change change = change(sessionId, CHANGE_WAIT)) {
                remove(name);
                sync.forget(sessionId);
                homes.remove(sessionId);
                loginSeen.remove(sessionId);
                usedHere.remove(sessionId);
                putOff.remove(sessionId);
                profiles.forget(sessionId);
                records.delete(sessionId);
            } catch (IOException e) {
                log.warn("[sandbox] {} 를 지우지 못했다 — 정리가 다시 한다: {}", name, e.toString());
                Instant now = clock.instant();
                records.save(record.orElseGet(() -> new SandboxRecord(sessionId, self.instanceId(), name,
                        settings.image(), SandboxRecord.State.DISCARDING, now, null))
                        .withState(SandboxRecord.State.DISCARDING, now, null));
            }
        }
    }

    @Override
    public boolean hasBackgroundWork(String sessionId) {
        try {
            Optional<SandboxRecord> record = records.find(sessionId);
            if (record.isEmpty()) {
                return false;
            }
            String name = record.get().containerName();
            Optional<Found> found = inspect(name);
            if (found.isEmpty() || !found.get().running()) {
                return false;
            }
            return workRuns(name);
        } catch (IOException | RuntimeException e) {
            log.warn("[sandbox] {} 에 남은 프로세스가 있는지 알 수 없다: {}", sessionId, e.toString());
            return true;
        }
    }

    private boolean workRuns(String name) throws IOException {
        DockerResult seen = docker.run(ContainerArgs.backgroundScript(name), DOCKER_TIMEOUT);
        return !seen.ok() || !"none".equals(seen.output().trim());
    }

    @Override
    public void endProcesses(String sessionId) throws IOException {
        synchronized (lock(sessionId)) {
            Optional<SandboxRecord> record = records.find(sessionId);
            if (record.isEmpty()) {
                return;
            }
            SandboxRecord current = record.get();
            if (!mine(current)) {
                throw new SandboxUnavailableException("this session's sandbox is on another instance and cannot be used now");
            }
            if (turnElsewhere(sessionId, usedElsewhereWithin(current, TURN_APPEARS))) {
                throw new SandboxUnavailableException("a request of this session is running on another instance");
            }
            try (Change change = change(sessionId, CHANGE_WAIT)) {
                stop(current.containerName());
                if (current.state() == SandboxRecord.State.RUNNING) {
                    records.save(current.withState(SandboxRecord.State.STOPPED, current.lastUsedAt(), clock.instant()));
                }
            } catch (SandboxUnavailableException e) {
                throw e;
            } catch (IOException e) {
                throw unavailable("ending the processes in the sandbox failed", e);
            }
        }
    }

    // ===== 수명 =====

    /** 이 대화의 컨테이너를 돌고 있게 하고 이름을 돌려준다. */
    String ensureRunning(String userId, String sessionId) throws IOException {
        return ensureRunning(userId, sessionId, null);
    }

    /**
     * @param ownTools 이 컨테이너가 자기 도구를 쓰는 오케스트레이터의 것이어야 하는가. null 이면 있는 컨테이너가 어느 것이든 그대로 두고,
     *                 없으면 표준으로 만든다 — 셸 호출 같은 곳이 오케스트레이터의 컨테이너를 표준으로 바꾸지 않게 한다
     */
    String ensureRunning(String userId, String sessionId, Boolean ownTools) throws IOException {
        try {
            return ensureRunningLocked(userId, sessionId, ownTools);
        } catch (SandboxUnavailableException e) {
            throw e;
        } catch (IOException e) {
            // docker 가 안 닿거나 시간이 지났다 — 모델에게는 주소도 docker 의 말도 없이 쓸 수 없다고만 간다.
            throw unavailable("the sandbox runtime could not be used", e);
        }
    }

    private String ensureRunningLocked(String userId, String sessionId, Boolean ownTools) throws IOException {
        synchronized (lock(sessionId)) {
            // 쓴다고 적으면 다른 인스턴스가 언제 썼는지가 덮인다 — 그 앞에 본다.
            boolean justUsedElsewhere = settings.shared()
                    && records.find(sessionId).filter(r -> usedElsewhereWithin(r, TURN_APPEARS)).isPresent();
            // 쓴다고 먼저 적는다 — 적혔으면 다른 인스턴스의 유휴 정지는 이 컨테이너를 고르지 못한다. 그대로 쓸 수 있는지는 그 뒤에 본다.
            if (settings.shared() && records.use(sessionId, null, clock.instant())) {
                Optional<String> asItIs = bring(userId, sessionId, ownTools, true, false);
                if (asItIs.isPresent()) {
                    return asItIs.get();
                }
            }
            try (Change change = change(sessionId, CHANGE_WAIT)) {
                return bring(userId, sessionId, ownTools, false, justUsedElsewhere).orElseThrow();
            }
        }
    }

    /** @param onlyAsItIs 도는 컨테이너를 그대로 쓸 수 있을 때만 이름을 준다 — 띄우거나 바꾸거나 만들어야 하면 비어 있다 */
    private Optional<String> bring(String userId, String sessionId, Boolean ownTools, boolean onlyAsItIs,
                                   boolean justUsedElsewhere) throws IOException {
        Optional<SandboxRecord> record = records.find(sessionId);
        if (record.isPresent() && !mine(record.get())) {
            throw new SandboxUnavailableException(
                    "this session's sandbox is on another instance and cannot be used now");
        }
        String name = ContainerArgs.name(sessionId);
        Path local = files.directory(userId, sessionId).toAbsolutePath().normalize();
        // 대화가 고른 프로필이 이 컨테이너의 이미지와 환경이다 — 고른 것이 없으면 배포의 기본이다.
        SandboxEnvironment environment = SandboxEnvironment.of(settings, profiles.profileOf(sessionId).orElse(null));
        Optional<Found> found = inspect(name);
        boolean own = ownTools != null ? ownTools : found.map(Found::own).orElse(false);
        if (own && !settings.ownToolsReady()) {
            throw new SandboxUnavailableException("the sandbox cannot run an orchestrator that brings its own tools here");
        }
        String image = own ? settings.orchestratorImage() : environment.image();
        if (found.isPresent()) {
            Found f = found.get();
            if (!sessionId.equals(f.session())) {
                throw new SandboxUnavailableException("the sandbox name is taken by another session");
            }
            boolean same = image.equals(f.image()) && f.own() == own
                    && (own ? ContainerArgs.layoutOfOwn(settings, environment)
                            : ContainerArgs.layoutOf(settings, environment)).equals(f.layout());
            if (own && ownTools == null && f.running()) {
                // 컨테이너 안에서 오케스트레이터의 세션이 산다 — 바뀐 환경은 다음에 세션을 열 때 선다(orchestratorEnvironment).
                touch(sessionId, name, record, f.image());
                return Optional.of(name);
            }
            putOff.remove(sessionId);
            if (same && f.running()) {
                touch(sessionId, name, record, image);
                return Optional.of(name);
            }
            if (onlyAsItIs) {
                return Optional.empty();
            }
            if (f.running() && turnElsewhere(sessionId, justUsedElsewhere)) {
                // 바꾸면 그 턴의 명령이 끊긴다 — 옛 이미지로라도 그대로 쓰고, 바꾸는 것은 그 턴이 끝난 뒤의 호출이 한다.
                if (f.own() != own) {
                    throw new SandboxUnavailableException("a request of this session is running on another instance");
                }
                touch(sessionId, name, record, f.image());
                return Optional.of(name);
            }
            // 종류가 다르면 옛 컨테이너로는 이 호출을 할 수 없다 — 그때는 작업이 돌아도 바꾼다.
            if (f.running() && f.own() == own && workRuns(name)) {
                log.info("[sandbox] {} 의 환경이 바뀌었지만 백그라운드 작업이 돈다 — 끝난 뒤의 호출이 바꾼다", name);
                putOff.put(sessionId, f.image() + "|" + f.layout());
                touch(sessionId, name, record, f.image());
                return Optional.of(name);
            }
            if (same && start(name)) {
                log.info("[sandbox] {} 를 다시 띄웠다", name);
                touch(sessionId, name, record, image);
                tellEmptied(sessionId);
                return Optional.of(name);
            }
            // 이미지가 바뀌었다 — 컨테이너만 바꾸고 볼륨(작업 공간)은 그대로 둔다.
            log.info("[sandbox] {} 의 환경이 바뀌었다(이미지 {} → {}) — 컨테이너를 바꾼다(볼륨은 유지)", name, f.image(),
                    image);
            removeContainer(name);
        }
        if (onlyAsItIs) {
            return Optional.empty();
        }
        create(name, sessionId, userId, local, environment, own);
        touch(sessionId, name, record, image);
        if (record.isPresent()) {
            tellEmptied(sessionId);
        }
        return Optional.of(name);
    }

    // local 은 이 JVM 의 작업 공간 디렉토리다 — 컨테이너 사용자를 그 소유자로 정하는 데만 쓰고 docker 에는 가지 않는다.
    private void create(String name, String sessionId, String userId, Path local, SandboxEnvironment environment,
                        boolean own) throws IOException {
        String user = user(local);
        // 볼륨의 outputs/ 하위 경로는 마운트 전에 있어야 한다 — 컨테이너가 먼저 만들 수 없다. 새 볼륨이면 파일도 이때 넣는다.
        if (ensureVolume(name, sessionId)) {
            sync.seed(userId, sessionId, name, user);
        } else {
            sync.reopen(name, user);
        }
        DockerResult run = docker.run(ContainerArgs.run(name, sessionId, settings, environment, user, own, netToken.apply(sessionId),
                        remoteToken.apply(sessionId)),
                CREATE_TIMEOUT);
        if (run.ok()) {
            return;
        }
        // 다른 호출이 같은 이름을 먼저 만들었으면 그것을 쓴다 — 그 컨테이너가 이 대화의 것일 때만.
        Optional<Found> won = inspect(name);
        if (won.isPresent() && sessionId.equals(won.get().session())) {
            if (!won.get().running()) {
                start(name);
            }
            return;
        }
        log.warn("[sandbox] docker run 실패 name={}: {}", name, run.output());
        throw new SandboxUnavailableException("the sandbox could not be started");
    }

    // 볼륨은 이 대화의 이름 있는 볼륨이다. 호스트 경로를 가리키는 옛 배치의 볼륨이 있으면 바꿔 만든다 — 파일은 작업 공간에 있다.
    // @return 볼륨을 방금 만들었는가
    private boolean ensureVolume(String name, String sessionId) throws IOException {
        DockerResult existing = docker.run(List.of("volume", "inspect", "--format", "{{index .Options \"device\"}}", name),
                DOCKER_TIMEOUT);
        if (existing.ok()) {
            String device = existing.output().trim();
            if (device.isEmpty() || device.equals("<no value>")) {
                return false;
            }
            DockerResult rm = docker.run(List.of("volume", "rm", name), DOCKER_TIMEOUT);
            if (!rm.ok()) {
                throw new SandboxUnavailableException("the sandbox volume could not be replaced");
            }
        } else if (!gone(existing)) {
            log.warn("[sandbox] volume inspect 실패 name={}: {}", name, existing.output());
            throw new SandboxUnavailableException("the sandbox runtime does not answer");
        }
        DockerResult created = docker.run(ContainerArgs.volumeCreate(name, sessionId), DOCKER_TIMEOUT);
        if (!created.ok()) {
            log.warn("[sandbox] volume create 실패 name={}: {}", name, created.output());
            throw new SandboxUnavailableException("the sandbox volume could not be made");
        }
        return true;
    }

    private boolean start(String name) throws IOException {
        return docker.run(List.of("start", name), DOCKER_TIMEOUT).ok();
    }

    /** 컨테이너를 멈춘다(볼륨은 유지). 이미 멈췄거나 없어도 된다. */
    void stop(String name) throws IOException {
        DockerResult r = docker.run(List.of("stop", "--time", "5", name), DOCKER_TIMEOUT);
        if (!r.ok() && !gone(r)) {
            throw new IOException("docker stop failed: " + r.output());
        }
    }

    /** 컨테이너와 볼륨을 지운다. 없어도 된다. */
    void remove(String name) throws IOException {
        removeContainer(name);
        DockerResult volume = docker.run(List.of("volume", "rm", name), DOCKER_TIMEOUT);
        if (!volume.ok() && !gone(volume)) {
            throw new IOException("docker volume rm failed: " + volume.output());
        }
    }

    private void removeContainer(String name) throws IOException {
        DockerResult r = docker.run(List.of("rm", "-f", name), DOCKER_TIMEOUT);
        if (!r.ok() && !gone(r)) {
            throw new IOException("docker rm failed: " + r.output());
        }
    }

    // docker 에 닿지 못한 오류에도 no such 가 있다(no such host, no such file or directory) — 그것은 없다는 답이 아니다.
    private static boolean gone(DockerResult r) {
        return NOT_THERE.matcher(r.output()).find();
    }

    private record Found(String session, String image, String layout, boolean running, boolean own) {
    }

    private Optional<Found> inspect(String name) throws IOException {
        DockerResult r = docker.run(List.of("inspect", "--type", "container", name), DOCKER_TIMEOUT);
        if (!r.ok()) {
            if (gone(r)) {
                return Optional.empty();
            }
            log.warn("[sandbox] docker inspect 실패 name={}: {}", name, r.output());
            throw new SandboxUnavailableException("the sandbox runtime does not answer");
        }
        JsonNode root = JSON.readTree(r.output());
        JsonNode box = root.isArray() && !root.isEmpty() ? root.get(0) : root;
        JsonNode labels = box.path("Config").path("Labels");
        return Optional.of(new Found(labels.path(ContainerArgs.LABEL_SESSION).asText(null),
                labels.path(ContainerArgs.LABEL_IMAGE).asText(null), labels.path(ContainerArgs.LABEL_LAYOUT).asText(null),
                box.path("State").path("Running").asBoolean(false),
                ContainerArgs.KIND_OWN.equals(labels.path(ContainerArgs.LABEL_KIND).asText(null))));
    }

    private void touch(String sessionId, String name, Optional<SandboxRecord> record, String image) {
        Instant now = clock.instant();
        usedHere.put(sessionId, now);
        // 다른 인스턴스가 그새 DISCARDING 으로 적었으면 남긴다 — 덮으면 턴이 끝나도 정리가 거두지 않는다.
        if (settings.shared() && records.running(sessionId, name, image, now)) {
            return;
        }
        try {
            records.save(new SandboxRecord(sessionId,
                    record.map(SandboxRecord::instanceId).orElse(self.instanceId()), name, image,
                    SandboxRecord.State.RUNNING, now, null));
        } catch (RuntimeException e) {
            // 공유 docker 에서 두 인스턴스가 같은 대화의 첫 줄을 동시에 적었다 — 진 쪽은 이긴 쪽의 줄을 보고 그대로 쓴다.
            if (records.find(sessionId).isEmpty()) {
                throw e;
            }
        }
    }

    // ===== 경로·사용자 =====

    // 컨테이너의 사용자는 작업 공간 디렉토리의 소유자다 — 볼륨의 파일이 이 JVM 의 파일과 같은 소유자 번호를 갖는다.
    private String user(Path local) throws IOException {
        if (!settings.user().isEmpty()) {
            return settings.user();
        }
        try {
            return Files.getAttribute(local, "unix:uid") + ":" + Files.getAttribute(local, "unix:gid");
        } catch (UnsupportedOperationException | IllegalArgumentException e) {
            throw new SandboxUnavailableException("the sandbox user is unknown — set quvi.agent.sandbox.user", e);
        }
    }

    // ===== 동시성 =====

    private boolean mine(SandboxRecord record) {
        return settings.shared() || self.instanceId().equals(record.instanceId());
    }

    private Object lock(String sessionId) {
        return locks.computeIfAbsent(sessionId, k -> new Object());
    }

    private void enter(String sessionId) {
        busy.computeIfAbsent(sessionId, k -> new AtomicInteger()).incrementAndGet();
    }

    private void leave(String sessionId) {
        // 쓰임을 먼저 적는다 — 놓은 뒤에 적으면 그 사이의 정리가 방금 끝난 긴 일을 오래전의 것으로 본다.
        try {
            Instant now = clock.instant();
            usedHere.put(sessionId, now);
            records.use(sessionId, settings.shared() ? null : self.instanceId(), now);
        } finally {
            AtomicInteger count = busy.get(sessionId);
            if (count != null && count.decrementAndGet() <= 0) {
                busy.remove(sessionId, count);
            }
        }
    }

    /**
     * 지금 일이 도는 컨테이너를 쓰는 중이라고 다시 적는다 — {@link #busy} 는 이 인스턴스만 알아서, docker 를 나눠 쓰는 다른 인스턴스는 이
     * 시각으로만 유휴를 판정한다. 유휴 한도보다 훨씬 자주 불러야 한다.
     */
    void keepBusy() {
        if (!settings.shared()) {
            return;
        }
        for (String sessionId : busy.keySet()) {
            try {
                Instant now = clock.instant();
                usedHere.put(sessionId, now);
                records.use(sessionId, null, now);
            } catch (RuntimeException e) {
                log.warn("[sandbox] {} 를 쓰는 중이라고 적지 못했다 — 다음 차례에 다시: {}", sessionId, e.toString());
            }
        }
    }

    // 다른 인스턴스의 턴이 도는 컨테이너는 멈추지도 바꾸지도 지우지도 않는다. heartbeat 가 끊겼던 뒤에도 이것이 막는다.
    private boolean turnElsewhere(String sessionId) {
        return settings.shared() && records.turnElsewhere(sessionId, self.instanceId());
    }

    // DB 와 이 JVM 의 시각 정밀도가 달라 1초를 뺀다.
    private boolean usedElsewhereWithin(SandboxRecord record, Duration window) {
        Instant here = usedHere.get(record.sessionId());
        return settings.shared() && record.state() == SandboxRecord.State.RUNNING
                && record.lastUsedAt().isAfter(clock.instant().minus(window))
                && (here == null || record.lastUsedAt().isAfter(here.plusSeconds(1)));
    }

    /**
     * 다른 인스턴스의 턴이 도는가.
     *
     * @param justUsed 다른 인스턴스가 방금 쓴 컨테이너면 true — 그 턴이 DB 에 설 때까지 잠깐 기다려 보고 답한다
     */
    private boolean turnElsewhere(String sessionId, boolean justUsed) throws SandboxUnavailableException {
        long deadline = System.nanoTime() + (justUsed ? TURN_APPEARS.toNanos() : 0);
        while (!turnElsewhere(sessionId)) {
            if (System.nanoTime() >= deadline) {
                return false;
            }
            pause(500);
        }
        return true;
    }

    private static void pause(long millis) throws SandboxUnavailableException {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SandboxUnavailableException("interrupted while another instance uses this session's sandbox", e);
        }
    }

    /** 한 대화의 컨테이너를 바꾸는 동안 — 닫으면 다음 인스턴스가 바꿀 수 있다. */
    private interface Change extends AutoCloseable {
        @Override
        void close();
    }

    // 이 JVM 안의 순서는 lock() 이, 인스턴스 사이의 순서는 lease 가 진다. lock() 을 쥐고 부른다.
    private Change change(String sessionId, Duration wait) throws SandboxUnavailableException {
        LeaseService service = settings.shared() ? leases : null;
        if (service == null) {
            return () -> { };
        }
        String key = "sandbox:" + ContainerArgs.name(sessionId);
        long deadline = System.nanoTime() + wait.toNanos();
        while (!service.tryAcquire(key, CHANGE_LEASE_SECONDS)) {
            if (System.nanoTime() >= deadline) {
                throw new SandboxUnavailableException("another instance is changing this session's sandbox; try again");
            }
            pause(200);
        }
        return () -> service.release(key);
    }

    /**
     * 주기 정리 한 번 — 유휴로 멈추고(볼륨 유지), 오래 멈춘 것을 볼륨과 함께 지우고, 지우다 만 것을 마저 지운다. 공유가 아닌 배포에서는
     * 이 인스턴스가 만든 것만 건드린다. 두 번 돌아도 같은 결과다.
     *
     * @return 바꾼 컨테이너 수
     */
    public int reap() {
        String scope = settings.shared() ? null : self.instanceId();
        Instant now = clock.instant();
        int changed = 0;
        if (!settings.idleTtl().isZero()) {
            for (SandboxRecord r : records.idle(now.minus(settings.idleTtl()), scope)) {
                changed += reapOne(r.sessionId(), current -> {
                    if (current.state() != SandboxRecord.State.RUNNING
                            || !current.lastUsedAt().isBefore(now.minus(settings.idleTtl())) || isBusy(current.sessionId())
                            || held.test(current.sessionId())
                            || !records.stopIdle(current.sessionId(), now.minus(settings.idleTtl()), clock.instant())) {
                        return false;
                    }
                    try {
                        stop(current.containerName());
                    } catch (IOException e) {
                        records.save(current);
                        throw e;
                    }
                    return true;
                });
            }
        }
        if (!settings.stoppedTtl().isZero()) {
            for (SandboxRecord r : records.stoppedBefore(now.minus(settings.stoppedTtl()), scope)) {
                changed += reapOne(r.sessionId(), current -> {
                    if (current.state() != SandboxRecord.State.STOPPED
                            || !current.stoppedAt().isBefore(now.minus(settings.stoppedTtl()))) {
                        return false;
                    }
                    remove(current.containerName());
                    sync.forget(current.sessionId());
                    homes.remove(current.sessionId());
                    usedHere.remove(current.sessionId());
                    records.delete(current.sessionId());
                    return true;
                });
            }
        }
        for (SandboxRecord r : records.discarding(scope)) {
            changed += reapOne(r.sessionId(), current -> {
                // 미뤄 둔 것은 그새 시작한 턴이 DB 에 보일 만큼 지난 뒤에 거둔다. 미루게 한 턴이 이 인스턴스의 것일 수도 있다.
                if (current.state() != SandboxRecord.State.DISCARDING
                        || settings.shared() && (current.lastUsedAt().isAfter(clock.instant().minus(DISCARD_AFTER))
                                || isBusy(current.sessionId()) || records.turnElsewhere(current.sessionId(), null))) {
                    return false;
                }
                remove(current.containerName());
                sync.forget(current.sessionId());
                homes.remove(current.sessionId());
                usedHere.remove(current.sessionId());
                records.delete(current.sessionId());
                return true;
            });
        }
        return changed;
    }

    @FunctionalInterface
    private interface Step {
        boolean apply(SandboxRecord current) throws IOException;
    }

    // 정리의 한 대화 — 같은 잠금 안에서 행을 다시 읽어 그새 쓰였거나 다른 인스턴스의 것이 됐으면 건드리지 않는다.
    private int reapOne(String sessionId, Step step) {
        synchronized (lock(sessionId)) {
            try (Change change = change(sessionId, Duration.ZERO)) {
                Optional<SandboxRecord> current = records.find(sessionId);
                return current.isPresent() && mine(current.get()) && !turnElsewhere(sessionId)
                        && step.apply(current.get()) ? 1 : 0;
            } catch (IOException | RuntimeException e) {
                log.warn("[sandbox] {} 정리 실패 — 다음 차례에 다시: {}", sessionId, e.toString());
                return 0;
            }
        }
    }

    private boolean isBusy(String sessionId) {
        AtomicInteger count = busy.get(sessionId);
        return count != null && count.get() > 0;
    }

    /** 통로가 끝나거나 끊기면 한 번 놓는다. */
    private static final class Tracked implements SessionProcess {
        private final SessionProcess inner;
        private final Runnable release;
        private final java.util.concurrent.atomic.AtomicBoolean released = new java.util.concurrent.atomic.AtomicBoolean();

        Tracked(SessionProcess inner, Runnable release) {
            this.inner = inner;
            this.release = release;
        }

        @Override
        public void writeLine(String line) throws IOException {
            inner.writeLine(line);
        }

        @Override
        public String readLine() throws IOException {
            String line = inner.readLine();
            if (line == null) {
                done();
            }
            return line;
        }

        @Override
        public boolean waitForExit(Duration timeout) throws InterruptedException {
            boolean ended = inner.waitForExit(timeout);
            if (ended) {
                done();
            }
            return ended;
        }

        @Override
        public void destroy() {
            inner.destroy();
            done();
        }

        @Override
        public Optional<ProcessEnd> end() {
            return inner.end();
        }

        private void done() {
            if (released.compareAndSet(false, true)) {
                release.run();
            }
        }
    }
}
