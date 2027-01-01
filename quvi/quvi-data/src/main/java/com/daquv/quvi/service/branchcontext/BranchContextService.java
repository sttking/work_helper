package com.daquv.quvi.service.branchcontext;

import com.daquv.quvi.service.agentcustomcontext.CustomContextSelection;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.QuviBotBranchPointer;
import com.daquv.quvi.service.workflow.QuviBotSessionStore;
import com.daquv.quvi.service.sl.SlVersionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Branch lifecycle 의 single entry point — terminal layer 는 본 service 만 호출하면 active main /
 * branch resolve · transition · ThreadLocal propagation 이 모두 처리됨.
 *
 * <p>설계 의도: 호출자가 {@code slVersionService}, {@code ConsoleBranchContext} 같은 detail 을 모르게 한다.
 * 콘솔이 Branch 를 저절로 파는 길은 없다 — main 에서 고치려면 agent 가 CreateBranch 로 연다({@link #openForOperator}).
 * 저절로 파는 것은 MCP 정방향의 첫 쓰기({@link #forkBranchForUser}) 하나뿐이다.
 */
@Slf4j
@Service
public class BranchContextService {

    private final SlVersionService slVersionService;
    private final BranchNameGenerator branchNameGenerator;
    private final QuviBotSessionStore sessionStore;
    private final QuviBotBranchPointerStore pointerStore;
    private final McpBranchPointerStore mcpPointerStore;
    private final Clock clock;

    @Autowired
    public BranchContextService(SlVersionService slVersionService, BranchNameGenerator branchNameGenerator,
                                QuviBotSessionStore sessionStore, QuviBotBranchPointerStore pointerStore,
                                McpBranchPointerStore mcpPointerStore) {
        this(slVersionService, branchNameGenerator, sessionStore, pointerStore, mcpPointerStore,
                Clock.systemDefaultZone());
    }

    BranchContextService(SlVersionService slVersionService, BranchNameGenerator branchNameGenerator,
                         QuviBotSessionStore sessionStore, QuviBotBranchPointerStore pointerStore,
                         McpBranchPointerStore mcpPointerStore, Clock clock) {
        this.slVersionService = slVersionService;
        this.branchNameGenerator = branchNameGenerator;
        this.sessionStore = sessionStore;
        this.pointerStore = pointerStore;
        this.mcpPointerStore = mcpPointerStore;
        this.clock = clock;
    }

    /** Terminal 이 받는 branch 정보 snapshot — wire dto 와 독립. */
    public record BranchSnapshot(Long versionId, String branchName, boolean isMain) {}

    /** Agent worker thread propagation 용 opaque token. */
    public record ContextToken(ConsoleBranchContext.State state) {}

    /**
     * turn 시작점의 Branch, 또는 새로 연 Branch — caller 가 versionId 만 보면 충분하지만, 새로 열었는지와
     * branch 이름은 tool 응답·로깅·status bar 변화 설명에 유용.
     */
    public record EnsureResult(Long versionId, String branchName, boolean wasForked) {}

    /**
     * TUI session 시작 시 호출. universeId 가 null 이면 설정된 Universe 없음 — listener 한 번
     * 비어있는 snapshot 으로 통보. 있으면 main 으로 resolve 후 listener 통보.
     */
    public void attachSession(Long universeId, Consumer<BranchSnapshot> listener) {
        Consumer<ConsoleBranchContext.State> internalListener = state ->
                listener.accept(toSnapshot(state));
        ConsoleBranchContext.init(universeId, internalListener);
        resolveAndSetMain(universeId, listener);
    }

    /** Session 종료 시 호출 — ThreadLocal cleanup. */
    public void detachSession() {
        ConsoleBranchContext.clear();
    }

    /** Worker thread 가 받은 token 으로 ThreadLocal 설치. */
    public void adopt(ContextToken token) {
        ConsoleBranchContext.adopt(token.state());
    }

    /**
     * 이 스레드의 접속 상태를 turn 몫으로 떼어 낸다 — turn 의 branch 변화는 {@code listener} 로만 나가고 접속 상태는
     * 그대로다. 접속이 그 session 을 보고 있으면 turn 이 끝난 뒤 {@link #followBranch} 로 따라간다.
     */
    public ContextToken forkForTurn(Consumer<BranchSnapshot> listener) {
        ConsoleBranchContext.State state = ConsoleBranchContext.snapshot();
        if (state == null) {
            return new ContextToken(null);
        }
        return new ContextToken(state.fork(s -> listener.accept(toSnapshot(s))));
    }

    /** 끝난 turn 이 남긴 branch 를 이 접속이 따른다 — 이미 같으면 아무것도 하지 않는다. */
    public void followBranch(Long versionId, String branchName) {
        if (versionId == null || versionId.equals(ConsoleBranchContext.currentVersionId())) {
            return;
        }
        ConsoleBranchContext.setActiveBranch(versionId, branchName);
    }

    /**
     * 대화 turn 의 시작점 — 이 접속이 쓰던 살아있는 Branch, 없으면 main. main 이어도 fork 하지 않는다: 읽기만 하는 turn 이
     * Branch 를 만들지 않게, Branch 는 agent 가 CreateBranch 로 연다({@link #openForOperator}).
     *
     * @throws IllegalStateException active Universe 미설정 (init 안 됨)
     */
    public EnsureResult resolveActiveBranch(String userId) {
        Long activeVersionId = ConsoleBranchContext.currentVersionId();
        String activeName = ConsoleBranchContext.currentBranchName();
        Long universeId = ConsoleBranchContext.currentUniverseId();

        if (universeId == null || activeVersionId == null) {
            throw new IllegalStateException(
                    "Active Universe/branch not initialized — cannot resolve branch for userId=" + userId);
        }

        boolean isMain = activeName == null || activeName.equalsIgnoreCase(LayerVersion.MAIN_BRANCH_NAME);
        if (!isMain && !isLiveBranch(activeVersionId)) {
            // ctx 가 가리키던 branch 가 이 session 밖에서 닫혔다 — 같은 화면의 version 줄에서 merge 를 누른
            // 경우가 대표적이다. ctx 는 접속 수명 내내 살아 있어 그대로 두면 편집이 죽은 branch 에
            // 떨어지고 그 편집은 어디로도 가지 못한다. main 으로 내려, 고치려면 agent 가 main 에서 새 Branch 를
            // 열게 한다(새 Branch 의 base 도 main 이어야 한다 — 죽은 branch 에서 갈라지면 안 된다).
            log.info("active branch {} is closed — falling back to main (userId={})", activeName, userId);
            sessionStore.clearBranch(currentSessionId());
            forgetOperatorBranch(userId, universeId);
            resolveAndSetMain(universeId, null);   // listener trigger → 화면의 version 줄도 즉시 main
            activeVersionId = ConsoleBranchContext.currentVersionId();
            activeName = ConsoleBranchContext.currentBranchName();
            if (activeVersionId == null) {
                throw new IllegalStateException("No main version for universeId=" + universeId);
            }
            isMain = true;
        }
        if (!isMain) {
            // session ctx 가 이미 branch — 그대로 사용. 다만 session 키 영속이 비어 있으면 여기서 채운다:
            // 접속 직후 version 줄에서 고른 경우(switchBranchById) 그 시점엔 session id 가 없어(첫 턴에
            // lazy 발급) 저장될 키가 없었다. 안 채우면 재연결 때 ctx 가 main 으로 리셋되고 validPersistedBranch 도
            // 비어 있어 같은 작업이 그 Branch 를 잃는다.
            String sid = currentSessionId();
            if (sid != null && !activeVersionId.equals(sessionStore.loadBranch(sid))) {
                sessionStore.saveBranch(sid, activeVersionId);
            }
            rememberOperatorBranch(userId, universeId, activeVersionId);
            return new EnsureResult(activeVersionId, activeName, false);
        }

        // session ctx 는 main — 영속된 active branch 를 먼저 참조. 재연결/session 재생성으로 ctx 가 main 으로
        // 리셋되거나, agent worker thread 가 연 Branch 가 session ctx 로 write-back 안 되는 구조라도, 영속
        // 포인터로 같은 branch 를 이어 쓴다 — 안 그러면 다음 turn 이 main 에 서서 그 Branch 를 잃는다.
        LayerVersion persisted = validPersistedBranch(userId, universeId);
        if (persisted != null) {
            ConsoleBranchContext.setActiveBranch(persisted.getVersionId(), persisted.getBranchName());
            rememberOperatorBranch(userId, universeId, persisted.getVersionId());
            return new EnsureResult(persisted.getVersionId(), persisted.getBranchName(), false);
        }
        return new EnsureResult(activeVersionId, LayerVersion.MAIN_BRANCH_NAME, false);
    }

    /**
     * main 위의 대화가 CreateBranch 로 여는 Branch. agent 스레드에서 불리므로 접속 상태({@code ConsoleBranchContext})에 기대지
     * 않고 인자로 받는다 — 새 Branch 는 session 키와 운영자 포인터에 영속돼 다음 turn·재연결이 이어받고, 이 접속의 상태에는
     * turn 이 끝난 뒤 {@link #adoptBranch} 로 반영한다.
     */
    public EnsureResult openForOperator(String branchName, String description, String userId, Long universeId,
                                        Long baseVersionId, String sessionId) {
        EnsureResult opened = openInSession(branchName, description, userId, universeId, baseVersionId, sessionId);
        rememberOperatorBranch(userId, universeId, opened.versionId());
        return opened;
    }

    /**
     * {@link #openForOperator} 와 같되 운영자 포인터를 옮기지 않는다 — 사람 없이 연 turn 의 Branch 다. 그 사람이 지금 다른 Branch
     * 에서 일하고 있으면 포인터가 옮겨지는 순간 그 사람의 version 줄과 eval 가 이 Branch 로 끌려간다. 새 Branch 는 session
     * 키에만 남아, 그 session 을 여는 사람이 이어받는다.
     */
    public EnsureResult openInSession(String branchName, String description, String userId, Long universeId,
                                      Long baseVersionId, String sessionId) {
        LayerVersion branch = slVersionService.createBranchForUniverse(
                universeId, branchName, description, userId, baseVersionId);
        if (sessionId != null) {
            sessionStore.saveBranch(sessionId, branch.getVersionId());
        }
        return new EnsureResult(branch.getVersionId(), branch.getBranchName(), true);
    }

    /** {@code versionId} 가 이 Universe 의 아직 열린(가리킬 수 있는) main 아닌 Branch 면 그것. 아니면 null. */
    public LayerVersion openBranch(Long universeId, Long versionId) {
        if (universeId == null || versionId == null) {
            return null;
        }
        return slVersionService.findVersionById(versionId)
                .filter(v -> isPointableStatus(v.getStatus()))
                .filter(v -> !LayerVersion.MAIN_BRANCH_NAME.equalsIgnoreCase(v.getBranchName()))
                .filter(v -> sameUniverse(universeId, v))
                .orElse(null);
    }

    /** turn 중에 생긴 Branch 를 이 접속의 활성 Branch 로 — 화면의 version 줄도 따라온다. */
    public void adoptBranch(EnsureResult forked) {
        ConsoleBranchContext.setActiveBranch(forked.versionId(), forked.branchName());
    }

    // ─── connection-owned 활성 sessionId passthrough ───

    /** 이 접속의 {@code mode} 활성 sessionId 설정 — {@code null} 이면 해제(다음 턴에 새 session). */
    public void setActiveSessionId(String mode, String sessionId) {
        ConsoleBranchContext.setSessionId(mode, sessionId);
    }

    /** "New session" 이 고른 custom context 선택 — 첫 turn 이 session 키에 영속할 때까지 접속이 든다. */
    public void setPendingCustomContext(CustomContextSelection selection) {
        ConsoleBranchContext.setPendingCustomContext(selection);
    }

    public CustomContextSelection takePendingCustomContext() {
        return ConsoleBranchContext.takePendingCustomContext();
    }

    /** 이 접속의 {@code mode} 활성 sessionId 조회 — 없으면 null(첫 턴에 발급). */
    public String activeSessionId(String mode) {
        return ConsoleBranchContext.currentSessionId(mode);
    }

    /**
     * branch 를 쓰지 않는 모드의 session 확보 — 활성 sessionId 가 없으면 발급해
     * 이 접속에 설치하고 돌려준다. QUVI_BOT 은 turn 시작의 branch resolve({@link #resolveActiveBranch})와 얽혀 있어 이 경로를 쓰지 않는다.
     *
     * <p>카탈로그 등재는 여기서 하지 않는다(첫 성공 저장 시 lazy) — 한 번도 저장에 도달하지 못한
     * session 이 목록에 남지 않게 하는 "빈 session 미등록" 불변을 지키기 위해서다.
     */
    public String ensureActiveSessionId(String mode) {
        String sessionId = ConsoleBranchContext.currentSessionId(mode);
        if (sessionId == null) {
            sessionId = UUID.randomUUID().toString();
            ConsoleBranchContext.setSessionId(mode, sessionId);
        }
        return sessionId;
    }

    /** 이 접속의 QUVI_BOT session — branch 영속 키. */
    private String currentSessionId() {
        return ConsoleBranchContext.currentSessionId(QuviBotSessionStore.MODE_QUVIBOT);
    }

    /**
     * 화면 위 version 줄이 고른 branch 로 이 접속을 전환한다 — {@link #switchBranch} 의 id-only 진입점.
     *
     * <p>{@code versionId} 가 null 이면 main 으로 되돌린다. 죽은 branch(merge/close)나 다른 Universe 의
     * branch 는 거절한다 — 거절하지 않으면 전환 직후의 편집이 되돌릴 수 없는 자리에 떨어진다.
     *
     * @throws IllegalStateException  active Universe 미설정, 또는 main version 부재
     * @throws IllegalArgumentException 없는 · 남의 Universe · 죽은 branch
     */
    public BranchSnapshot switchBranchById(Long versionId) {
        Long universeId = ConsoleBranchContext.currentUniverseId();
        if (universeId == null) {
            throw new IllegalStateException("Active Universe not set — cannot switch branch");
        }
        if (versionId == null) {
            LayerVersion main = slVersionService.findMainVersionForUniverse(universeId)
                    .orElseThrow(() -> new IllegalStateException("No main version for universeId=" + universeId));
            switchBranch(main.getVersionId(), LayerVersion.MAIN_BRANCH_NAME);
            return toSnapshot(ConsoleBranchContext.snapshot());
        }
        LayerVersion v = slVersionService.findVersionById(versionId).orElse(null);
        if (v == null || !sameUniverse(universeId, v)) {
            throw new IllegalArgumentException("branch not in this universe: versionId=" + versionId);
        }
        if (!isPointableStatus(v.getStatus())) {
            throw new IllegalArgumentException(
                    "branch is no longer open: " + v.getBranchName() + " (" + v.getStatus() + ")");
        }
        switchBranch(v.getVersionId(), v.getBranchName());
        return toSnapshot(ConsoleBranchContext.snapshot());
    }

    /**
     * version 줄·새 대화가 고른 branch 로 전환({@link #switchBranchById} 를 거친다). listener 자동 trigger → client status bar 갱신.
     * 운영자의 명시적 선택을 (userId, universeId) 로 영속 — 재연결/재시작에도 유지. main 도 선택이라 main 을 가리키게 둔다.
     */
    public void switchBranch(Long versionId, String branchName) {
        ConsoleBranchContext.setActiveBranch(versionId, branchName);
        String userId = AuthContext.getCurrentUserId();
        Long universeId = ConsoleBranchContext.currentUniverseId();
        if (userId == null || universeId == null) {
            return;
        }
        if (branchName == null || branchName.equalsIgnoreCase(LayerVersion.MAIN_BRANCH_NAME)) {
            sessionStore.clearBranch(currentSessionId());
            pointOperatorAtMain(userId, universeId);
        } else {
            sessionStore.saveBranch(currentSessionId(), versionId);
            rememberOperatorBranch(userId, universeId, versionId);
        }
    }

    /**
     * 브라우저에서 고른 branch 로 전환. {@link #switchBranch} 의 채널 중립판이다 — ThreadLocal
     * session 컨텍스트가 없는 HTTP 호출자가 쓴다.
     *
     * <p>포인터는 {@code (userId, universeId)} 키라 채널이 갈려도 같은 자리를 가리킨다. main 을
     * 고르면 포인터가 main 을 가리킨다 — {@link #switchBranch} 와 같은 규약이다.
     *
     * @param versionId null 이면 main 으로 되돌린다
     * @return 전환 후의 상태
     */
    public BranchSnapshot switchBranchForUser(String userId, Long universeId, Long versionId) {
        if (userId == null || universeId == null) {
            return new BranchSnapshot(null, null, false);
        }
        if (versionId == null) {
            pointOperatorAtMain(userId, universeId);
        } else {
            LayerVersion v = slVersionService.findVersionById(versionId).orElse(null);
            if (v == null || !sameUniverse(universeId, v)) {
                throw new IllegalArgumentException("branch not in this universe: versionId=" + versionId);
            }
            if (LayerVersion.MAIN_BRANCH_NAME.equalsIgnoreCase(v.getBranchName())) {
                pointOperatorAtMain(userId, universeId);
            } else {
                rememberOperatorBranch(userId, universeId, versionId);
            }
        }
        return resolveActiveBranchForUser(userId, universeId);
    }

    /**
     * 화면이 대화가 있는 session 으로 옮긴 뒤 — 그 session 의 영속 branch 로 ctx·status bar 를 재정렬한다(없거나 stale 이면
     * main). session 을 바꾸면 그 session 이 튜닝하던 branch 로 즉시 따라가도록.
     */
    public void refreshActiveBranch() {
        Long universeId = ConsoleBranchContext.currentUniverseId();
        if (universeId == null) {
            return;
        }
        String userId = AuthContext.getCurrentUserId();
        LayerVersion restore = validPersistedBranch(userId, universeId);
        if (restore != null) {
            ConsoleBranchContext.setActiveBranch(restore.getVersionId(), restore.getBranchName());
            rememberOperatorBranch(userId, universeId, restore.getVersionId());
        } else {
            // 고른 session 이 main 을 튜닝 중이면 이 접속도 main 이고, 포인터도 함께 푼다 — 안 그러면
            // quvibot 은 main, 다른 표면은 직전 branch 를 가리켜 둘이 갈린다.
            // 여기서는 포인터 fallback 을 쓰지 않는다: session 을 고른 것은 "이 session 의 상태로 가라"는 명시
            // 지시라, 다른 곳에서 고른 branch 로 끌려가면 고른 것과 다른 데로 간다.
            forgetOperatorBranch(userId, universeId);
            resolveAndSetMain(universeId, null, false);
        }
    }

    /**
     * 사람이 고르지 않고 session 에 들어올 때(주소·가장 최근·다시 붙기·빈 새 대화) — 그 session 의 영속 branch, 없으면
     * 운영자가 마지막으로 고른 branch(포인터), 그것도 없으면 main. 기본값이라 포인터를 건드리지 않는다.
     */
    public void resolveDefaultBranch() {
        resolveAndSetMain(ConsoleBranchContext.currentUniverseId(), null, true);
    }

    /**
     * "이 접속이 이 branch 로 작업 중" 을 알려 포인터 TTL 을 민다. <b>입력 진입점에서 한 번</b>
     * 호출한다 — 자연어 턴이든 슬래시 명령·따로 묻기·도는 turn 에 보탠 말이든 운영자가 그 branch 위에서 일하고
     * 있다는 사실은 같고, 턴을 여는 입력에서만 밀면 그 사이에 일한 사람의 pin 이 작업 도중 만료된다.
     *
     * <p>입력은 branch 선택이 아니라 갱신만 한다 — 포인터가 살아서 다른 branch 를 가리키면 건드리지 않는다(다른 탭의
     * 나중 명시 선택을 이 탭의 입력이 되돌리면 안 된다). 비었거나 만료됐으면 이 branch 로 다시 세운다.
     *
     * <p>main 위에선 아무 것도 하지 않는다 — 밀어둘 pin 이 없다. best-effort 라 실패해도 입력 처리를
     * 막지 않는다.
     */
    public void touchActiveBranch() {
        try {
            Long versionId = ConsoleBranchContext.currentVersionId();
            String branchName = ConsoleBranchContext.currentBranchName();
            Long universeId = ConsoleBranchContext.currentUniverseId();
            if (versionId == null || universeId == null) {
                return;
            }
            if (branchName == null || branchName.equalsIgnoreCase(LayerVersion.MAIN_BRANCH_NAME)) {
                return;
            }
            touchOperatorBranchForUser(AuthContext.getCurrentUserId(), universeId, versionId);
        } catch (Exception e) {
            log.debug("branch 포인터 touch 실패 (무시): {}", e.getMessage());
        }
    }

    /** Tool handler 가 active branch versionId 조회. null 가능 (TUI 외 호출). */
    public Long currentVersionId() {
        return ConsoleBranchContext.currentVersionId();
    }

    public String currentBranchName() {
        return ConsoleBranchContext.currentBranchName();
    }

    public Long currentUniverseId() {
        return ConsoleBranchContext.currentUniverseId();
    }

    /**
     * HTTP(비-WS) 컨텍스트에서 {@code (userId, universeId)} 의 현재 active quvibot branch 를
     * resolve 한다. ThreadLocal({@code ConsoleBranchContext}) 없이 동작 — eval 페이지가 silent main
     * 대신 quvibot 의 branch 를 따라가게 하는 소스다.
     *
     * <p><b>운영자 채널 포인터 하나만 본다</b> ({@link #rememberOperatorBranch}). quvibot 쪽에서 이
     * 접속의 branch 가 정해지는 모든 경로 — version 줄의 전환·agent 가 CreateBranch 로 연 Branch·attach 복원·session
     * 목록에서 고른 session — 가 이 포인터를 같은 값으로 맞추므로, 포인터를 읽는 것이 곧 "quvibot 이 지금 가리키는 branch" 를
     * 읽는 것이다. 소스를 하나로 두는 것 자체가 두 화면이 갈리지 않는다는 보증이다 — session 영속 같은
     * 두 번째 소스를 여기서 같이 보면 그쪽엔 시효가 없어 만료된 pin 이 되살아나고, 그 순간 두 화면이
     * 서로 다른 것을 말한다.
     *
     * <p>포인터가 없거나 만료({@link #OPERATOR_POINTER_TTL})·stale(merge/close/삭제·타 Universe)
     * 이면 main.
     */
    public BranchSnapshot resolveActiveBranchForUser(String userId, Long universeId) {
        if (universeId == null) {
            return new BranchSnapshot(null, null, false);
        }
        LayerVersion pointed = validOperatorPointerBranch(userId, universeId);
        if (pointed != null) {
            return new BranchSnapshot(pointed.getVersionId(), pointed.getBranchName(), false);
        }
        LayerVersion main = slVersionService.findMainVersionForUniverse(universeId).orElse(null);
        return main != null
                ? new BranchSnapshot(main.getVersionId(), LayerVersion.MAIN_BRANCH_NAME, true)
                : new BranchSnapshot(null, null, false);
    }

    /**
     * ThreadLocal({@code ConsoleBranchContext}) 없이 {@code (userId, universeId)} 의 main 에서 새 write-target
     * branch 를 fork 한다 — {@link #resolveActiveBranchForUser}(read-only)의 create 짝
     * MCP 정방향 진입점(밖의 frontier agent 가 driver 라
     * 서버측 {@code AgentExecutor} 가 루프에 없음)이 main 에 pin 된 session 의 첫 write 앞에서 호출한다.
     * write 핸들러는 {@code state.getVersionId()} 만 쓰므로 ThreadLocal 불필요.
     *
     * <p>⛔ <b>운영자 session 의 branch 포인터를 write 하지 말 것.</b> fork 결과를
     * {@code mostRecentSessionId} 가 가리키는 session 에 영속하면, 그 슬롯은 운영자가 지정한 적 없는
     * <i>가장 최근 updatedAt</i> 이라 탭이 여럿일 때 비결정적으로 운영자의 active branch 를 말없이
     * MCP branch 로 끌어간다(connection-owned 위반). fork 된 branch 는 {@code mcp-} prefix 로 version 줄의 Branch 목록에
     * 뜨므로 인계는 운영자의 명시 선택으로만 일어난다. 호출자(MCP session)는 결과를 pin 해 재-fork 를 막는다.
     *
     * @throws IllegalStateException active Universe 미설정 또는 main version 부재
     */
    public EnsureResult forkBranchForUser(String userId, Long universeId) {
        if (universeId == null) {
            throw new IllegalStateException("Active Universe not set — cannot fork branch for userId=" + userId);
        }
        LayerVersion main = slVersionService.findMainVersionForUniverse(universeId).orElse(null);
        if (main == null) {
            throw new IllegalStateException("No main version for universeId=" + universeId);
        }
        String prefix = BranchNameGenerator.PREFIX_MCP;
        String newName = branchNameGenerator.nextName(prefix, userId, universeId);
        String message = "Auto-fork by " + prefix + " (user=" + userId + ")";
        LayerVersion branch = slVersionService.createBranchForUniverse(
                universeId, newName, message, userId, main.getVersionId());
        return new EnsureResult(branch.getVersionId(), branch.getBranchName(), true);
    }

    // ─── MCP 정방향 채널 전용 branch 포인터 ───
    // 콘솔의 session 목록·active branch 와 다른 표의 행이다 — 운영자 포인터를 끌어가지 않는다(connection-owned).

    /**
     * 운영자 채널 포인터의 유효 기간 — <b>마지막 quvibot 활동(접속·턴)부터</b> 재는 sliding TTL.
     * 지나면 포인터를 버리고 main 으로 돌아간다.
     *
     * <p>pin 은 "지금 이 작업을 하는 중"이라는 뜻이지 영구 선언이 아니다. 시효가 없으면 어제 잠깐 판
     * branch 를 오늘 아침에도 계속 가리키게 되고, 화면에 그 이름이 떠 있다는 이유만으로 운영자가 자기
     * 컨텍스트를 오해한다. 활동 중에는 갱신되므로 작업을 방해하지 않는다.
     */
    private static final Duration OPERATOR_POINTER_TTL = Duration.ofHours(1);

    /**
     * 운영자가 지금 어느 branch 에서 일하는지를 <b>session 과 무관하게</b> 남긴다. 다른 표면(eval
     * 페이지)이 quvibot 의 branch 를 따라가기 위한 <b>표시용</b> 포인터다.
     *
     * <p>session 키 영속만으로는 이걸 못 한다: session id 는 첫 agent 턴에 lazy 발급되므로 접속 직후
     * version 줄에서 Branch 만 고르면 저장할 키 자체가 없어 {@code saveBranch} 가 통째로 no-op 이고, 서버에는
     * 아무 흔적도 남지 않는다. 그 상태에서 {@link #resolveActiveBranchForUser} 는 볼 것이 없어 main 을
     * 답했고, 그래서 eval 페이지가 quvibot 의 branch 를 따라가지 못했다.
     *
     * <p><b>어느 접속의 작업 대상도 바꾸지 않는다.</b> 접속이 실제로 쓰는 branch 는 여전히
     * {@code ConsoleBranchContext} + session 키 영속({@link #validPersistedBranch})이 정한다 —
     * connection-owned 는 그대로다. 탭이 여럿이면 마지막 명시 선택이 이긴다:
     * "운영자가 마지막으로 고른 branch" 가 이 포인터의 정의이며, 그 이상을 뜻하지 않는다.
     */
    private void rememberOperatorBranch(String userId, Long universeId, Long versionId) {
        if (userId == null || universeId == null || versionId == null) {
            return;
        }
        // 같은 branch 를 계속 쓰는 중이면 시각만 밀린다(sliding) — 작업하는 동안 TTL 이 만료되지 않는다.
        pointerStore.point(userId, universeId, versionId, LocalDateTime.now(clock));
    }

    /**
     * 운영자 화면이 branch 에 쓴 뒤 부른다 — 콘솔 입력 없이 화면에서만 일하는 사람의 포인터가 작업 도중
     * 만료되지 않게 민다. 만료되면 다음 접속이 main 에 착지하고, 거기서 고치면 branch 가 하나 더 생긴다.
     *
     * <p>쓰기는 branch 선택이 아니다. 포인터가 살아서 <b>다른</b> branch 를 가리키면 건드리지 않는다 —
     * 탭이 여럿이면 마지막 명시 선택이 이긴다. main 을 가리켜도 마찬가지다. 포인터가 비었거나 만료됐으면 지금 쓴
     * branch 로 다시 세운다: 그 사람이 지금 그 branch 에서 일한다는 가장 직접적인 증거다.
     */
    public void touchOperatorBranchForUser(String userId, Long universeId, Long versionId) {
        if (userId == null || universeId == null || versionId == null) {
            return;
        }
        LivePointer live = livePointer(userId, universeId);
        if (live != null && live.main()) {
            return;
        }
        LayerVersion pointed = live == null ? null : live.branch();
        if (pointed != null && !versionId.equals(pointed.getVersionId())) {
            return;
        }
        // PR_OPEN 도 다시 세운다 — 콘솔 입력은 PR 이 열린 branch 위에서도 온다(읽기·test).
        if (pointed == null && openBranch(universeId, versionId) == null) {
            return;
        }
        rememberOperatorBranch(userId, universeId, versionId);
    }

    /** 운영자 채널 포인터 해제 — 죽은 branch 를 내릴 때. 사람이 main 을 고른 것은 {@link #pointOperatorAtMain}. */
    private void forgetOperatorBranch(String userId, Long universeId) {
        if (userId == null || universeId == null) {
            return;
        }
        pointerStore.clear(userId, universeId);
    }

    /**
     * main 을 명시 선택했을 때 — 포인터를 지우지 않고 main 을 가리키게 한다. 지우면 "main 을 골랐다" 와 "만료됐다" 가
     * 같은 빈 행이 되어, 다른 탭이 이전 branch 에 쓰는 순간 {@link #touchOperatorBranchForUser} 가 그 branch 로
     * 다시 세운다.
     */
    private void pointOperatorAtMain(String userId, Long universeId) {
        if (userId == null || universeId == null) {
            return;
        }
        LayerVersion main = slVersionService.findMainVersionForUniverse(universeId).orElse(null);
        if (main == null) {
            forgetOperatorBranch(userId, universeId);
            return;
        }
        rememberOperatorBranch(userId, universeId, main.getVersionId());
    }

    /** 포인터의 지금 값 — main 을 가리키면 {@code main}, 아니면 가리키는 살아있는 branch. */
    private record LivePointer(boolean main, LayerVersion branch) {}

    /**
     * 운영자 채널 포인터가 가리키는 살아있는 branch. 없거나 stale(merge/close/삭제·타 Universe)이면
     * null + 포인터 정리. {@link #validPersistedBranch}(session 키)의 채널 판.
     */
    private LayerVersion validOperatorPointerBranch(String userId, Long universeId) {
        LivePointer live = livePointer(userId, universeId);
        return live == null ? null : live.branch();
    }

    /** 포인터 행을 읽어 만료·stale 을 정리하고 남은 값을 낸다. 빈 행이면 null. */
    private LivePointer livePointer(String userId, Long universeId) {
        if (userId == null || universeId == null) {
            return null;
        }
        QuviBotBranchPointer pointer = pointerStore.load(userId, universeId).orElse(null);
        if (pointer == null) {
            return null;
        }
        // main 을 가리키는 행은 만료도 stale 도 없다 — 붙들어 둔 작업이 없어 정리할 것이 없고, 지우면 위의 빈 행과 같아진다.
        // 병합이 main 의 versionId 를 바꾸므로 id 가 아니라 이름으로 본다.
        boolean main = slVersionService.findVersionById(pointer.getVersionId())
                .filter(v -> LayerVersion.MAIN_BRANCH_NAME.equalsIgnoreCase(v.getBranchName()))
                .filter(v -> sameUniverse(universeId, v))
                .isPresent();
        if (main) {
            return new LivePointer(true, null);
        }
        if (!pointer.getTouchedAt().isAfter(LocalDateTime.now(clock).minus(OPERATOR_POINTER_TTL))) {
            pointerStore.clear(userId, universeId);
            return null;
        }
        LayerVersion v = openBranch(universeId, pointer.getVersionId());
        if (v != null) {
            return new LivePointer(false, v);
        }
        pointerStore.clear(userId, universeId); // stale → 정리
        return null;
    }

    /**
     * MCP 채널이 {@code (userId, universeId)} 에서 마지막으로 쓰던 branch 를 복원한다 —
     * {@link #resolveActiveBranchForUser}(운영자의 TUI 포인터를 보는 것)의 <b>MCP 판</b>이다.
     *
     * <p>MCP session 은 유휴 TTL·client 재시작·서버 재기동으로 수시로 죽고, 프로토콜상 client 는 그때
     * 말없이 새 {@code initialize} 를 보낸다(MCP transport 규약 — "server MAY terminate
     * the session at any time", "client MUST start a new session"). 그 재접속이 이전 작업을 이어가게
     * 하는 것이 이 포인터의 존재 이유다. 없으면 재접속마다 main 에서 새로 fork 해, 오전 작업과 오후
     * 작업이 서로 다른 branch 로 갈라진다.
     *
     * <p>포인터가 없거나 stale(merge/close/삭제/타 Universe)이면 정리 후 main snapshot 을 준다.
     */
    public BranchSnapshot resolveMcpBranch(String userId, Long universeId) {
        if (userId == null || universeId == null) {
            return new BranchSnapshot(null, null, false);
        }
        Long persistedId = mcpPointerStore.load(userId, universeId);
        if (persistedId != null) {
            LayerVersion v = openBranch(universeId, persistedId);
            if (v != null) {
                return new BranchSnapshot(v.getVersionId(), v.getBranchName(), false);
            }
            mcpPointerStore.clear(userId, universeId); // stale → 정리
        }
        LayerVersion main = slVersionService.findMainVersionForUniverse(universeId).orElse(null);
        return main != null
                ? new BranchSnapshot(main.getVersionId(), LayerVersion.MAIN_BRANCH_NAME, true)
                : new BranchSnapshot(null, null, false);
    }

    /**
     * MCP 요청이 pin 할 Branch — {@link #resolveMcpBranch} 와 같되 낡은 포인터를 지우거나 main 으로 내리지 않고 그대로 낸다.
     * 사라진 Branch 의 pin 은 tool 호출이 main 으로 옮기며 사람에게 알린다 — 여기서 몰래 내리면 아무도 그 사실을 듣지 못한다.
     */
    public BranchSnapshot mcpChannelPin(String userId, Long universeId) {
        if (userId == null || universeId == null) {
            return new BranchSnapshot(null, null, false);
        }
        Long persistedId = mcpPointerStore.load(userId, universeId);
        if (persistedId != null) {
            LayerVersion v = slVersionService.findVersionById(persistedId).orElse(null);
            if (v == null || !LayerVersion.MAIN_BRANCH_NAME.equalsIgnoreCase(v.getBranchName())) {
                return new BranchSnapshot(persistedId, v == null ? null : v.getBranchName(), false);
            }
        }
        LayerVersion main = slVersionService.findMainVersionForUniverse(universeId).orElse(null);
        return main != null
                ? new BranchSnapshot(main.getVersionId(), LayerVersion.MAIN_BRANCH_NAME, true)
                : new BranchSnapshot(null, null, false);
    }

    /** MCP 채널의 branch 포인터 갱신 — fork 직후·명시 전환 시. best-effort. */
    public void rememberMcpBranch(String userId, Long universeId, Long versionId) {
        if (userId == null || universeId == null || versionId == null) {
            return;
        }
        mcpPointerStore.point(userId, universeId, versionId);
    }

    /** MCP 채널의 branch 포인터 해제 — main 을 명시 선택했을 때(다음 write 가 새로 fork 하도록). */
    public void forgetMcpBranch(String userId, Long universeId) {
        if (userId == null || universeId == null) {
            return;
        }
        mcpPointerStore.clear(userId, universeId);
    }

    // ─── internal ───

    /**
     * 목록 표시용 — {@code sessionId} 가 tuning 하던 branch 이름. 저장이 없거나 그 branch 가 닫혔으면 null(= main).
     * 읽기만 한다 — 어느 접속의 작업 대상도 바꾸지 않고, stale 정리도 하지 않는다(그건 그 session 이 열릴 때 한다).
     */
    public String sessionBranchName(String sessionId) {
        if (sessionId == null) {
            return null;
        }
        Long versionId = sessionStore.loadBranch(sessionId);
        if (versionId == null) {
            return null;
        }
        return slVersionService.findVersionById(versionId)
                .filter(v -> isPointableStatus(v.getStatus()))
                .map(LayerVersion::getBranchName)
                .orElse(null);
    }

    /** {@link #sessionBranchName} 의 여러 session 판 — 목록 한 쪽을 행마다 읽지 않게. main 인 session 은 map 에 없다. */
    public Map<String, String> sessionBranchNames(Collection<String> sessionIds) {
        Map<String, Long> versionBySession = sessionStore.loadBranches(sessionIds);
        if (versionBySession.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> nameByVersion = new HashMap<>();
        for (LayerVersion v : slVersionService.findVersionsByIds(new HashSet<>(versionBySession.values()))) {
            if (isPointableStatus(v.getStatus())) {
                nameByVersion.put(v.getVersionId(), v.getBranchName());
            }
        }
        Map<String, String> out = new HashMap<>();
        versionBySession.forEach((sessionId, versionId) -> {
            String name = nameByVersion.get(versionId);
            if (name != null) {
                out.put(sessionId, name);
            }
        });
        return out;
    }

    /**
     * 영속된 살아있는 branch 를 조회·검증. 존재하고 {@link #isPointableStatus 가리킬 수 있는 상태} 인
     * non-main branch 면 그 {@link LayerVersion} 반환, 아니면(없음/merge/close/삭제) null 반환 +
     * stale 포인터 정리. versionId lookup 이 곧 유효성 검사를 겸한다.
     */
    private LayerVersion validPersistedBranch(String userId, Long universeId) {
        if (userId == null || universeId == null) {
            return null;
        }
        String sessionId = currentSessionId();
        Long persistedId = sessionStore.loadBranch(sessionId);
        if (persistedId == null) {
            return null;
        }
        LayerVersion v = openBranch(universeId, persistedId);
        if (v != null) {
            return v;
        }
        sessionStore.clearBranch(sessionId); // stale → 정리
        return null;
    }

    /**
     * 작업 채널이 계속 가리켜도 되는 branch 상태인가.
     *
     * <p>{@code PR_OPEN} 을 포함한다 — PR 이 열려도 포인터는 그 branch 에 머물고 <b>편집 시도만</b>
     * 거부된다 (freeze 중 작업 컨텍스트). 자동으로 main 으로 되돌리면
     * 이후 편집이 main 에서 새 branch 를 fork 해 작업이 조용히 갈라지는데, 그 분기가 사용자에게 보이지
     * 않는다 (관측 불가능한 오염). PR 취소 시 포인터가 그대로 유효해 편집이 즉시 재개되고,
     * merge 시에는 branch 종료로 여기서 걸러진다.
     *
     * <p>{@code MERGED}/{@code CLOSED} 는 죽은 branch 이므로 계속 거부한다.
     */
    private static boolean isPointableStatus(LayerVersionStatus status) {
        return status == LayerVersionStatus.ACTIVE || status == LayerVersionStatus.PR_OPEN;
    }

    /** 이 versionId 가 아직 가리켜도 되는 branch 인가 — 조회 실패도 "아니다" 로 본다. */
    private boolean isLiveBranch(Long versionId) {
        return slVersionService.findVersionById(versionId)
                .map(v -> isPointableStatus(v.getStatus()))
                .orElse(false);
    }

    private void resolveAndSetMain(Long universeId, Consumer<BranchSnapshot> initialListenerIfMissing) {
        resolveAndSetMain(universeId, initialListenerIfMissing, true);
    }

    /**
     * @param allowOperatorPointer 이 접속의 session 에 branch 가 없을 때 운영자 포인터로 이어붙일지.
     *                             접속 attach·빈 session 은 true(직전 작업 이어가기), 고른 session
     *                             은 false(그 session 의 상태가 곧 지시).
     */
    private void resolveAndSetMain(Long universeId, Consumer<BranchSnapshot> initialListenerIfMissing,
                                   boolean allowOperatorPointer) {
        if (universeId == null) {
            // active Universe 미설정 — listener 직접 호출 (setActiveBranch 가 listener 호출 안 함).
            if (initialListenerIfMissing != null) {
                initialListenerIfMissing.accept(new BranchSnapshot(null, null, false));
            }
            return;
        }
        try {
            LayerVersion main = slVersionService.findMainVersionForUniverse(universeId).orElse(null);
            if (main != null) {
                String userId = AuthContext.getCurrentUserId();
                // (1) 이 접속이 잡은 session 의 영속 branch — 그 session 이 튜닝하던 대상이 가장 구체적이다.
                LayerVersion restore = validPersistedBranch(userId, universeId);
                // (2) 없으면 운영자가 마지막으로 고른 branch. session id 는 첫 턴에 lazy 발급이라, 접속 직후
                //     version 줄에서 Branch 만 고르고 페이지를 떠났다 돌아오면 (1) 에는 아무것도 없다 — 그때 main 으로
                //     떨어지면 방금 고른 branch 가 화면 이동만으로 사라진다(2026-07-27 회귀).
                if (restore == null && allowOperatorPointer) {
                    restore = validOperatorPointerBranch(userId, universeId);
                }
                if (restore != null) {
                    ConsoleBranchContext.setActiveBranch(restore.getVersionId(), restore.getBranchName());
                    // 이 접속이 지금 쓰는 branch 로 포인터를 맞춰 둔다 — 다른 표면(eval)이 방금
                    // 연 탭과 같은 branch 를 보게 한다. 같은 값이면 시각만 민다(접속도 활동이다).
                    rememberOperatorBranch(userId, universeId, restore.getVersionId());
                } else {
                    // main 으로 떨어지는 건 *기본값*이지 운영자의 명시 선택이 아니다 — 포인터를 건드리지
                    // 않는다 (포인터가 main 을 가리키는 것은 version 줄에서 main 을 고를 때만).
                    ConsoleBranchContext.setActiveBranch(main.getVersionId(), LayerVersion.MAIN_BRANCH_NAME);
                }
            } else {
                log.warn("No main version for universeId={}", universeId);
                if (initialListenerIfMissing != null) {
                    initialListenerIfMissing.accept(new BranchSnapshot(null, null, false));
                }
            }
        } catch (Exception e) {
            log.warn("Failed to resolve main for universeId={}", universeId, e);
            if (initialListenerIfMissing != null) {
                initialListenerIfMissing.accept(new BranchSnapshot(null, null, false));
            }
        }
    }

    private BranchSnapshot toSnapshot(ConsoleBranchContext.State state) {
        if (state == null) return new BranchSnapshot(null, null, false);
        return new BranchSnapshot(state.versionId(), state.branchName(), state.isMain());
    }

    /**
     * 포인터가 가리키는 branch 가 이 채널의 domain 것인가. DbSource 가 아니라 Universe 로 견주는 이유는
     * branch 가 매달린 곳이 Universe 이기 때문이다 — DbSource 로 견주면 한 Universe 가 소스를 여럿 들 때
     * 같은 domain 의 branch 를 남의 것으로 보고 지운다.
     */
    private boolean sameUniverse(Long universeId, LayerVersion v) {
        return universeId != null && universeId.equals(v.getUniverseId());
    }
}
