package com.daquv.quvi.service.branchcontext;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.service.agentcustomcontext.CustomContextSelection;
import lombok.extern.slf4j.Slf4j;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 콘솔 agent 접속의 active branch context — ThreadLocal 로 expose.
 *
 * <p>Server-side tool handler ({@code EditContextHandler}·{@code ExpressionEditHandler} 등) 가
 * "지금 어느 branch 에 써야 하는가" 를 알아야 함 — 호출자의 session
 * branch 만 편집. 본 context 가 그 정보의 source of truth.
 *
 * <p>Lifecycle: 접속 시작 시 {@link #init}(Universe 와 listener 만 — branch 는 이어지는 {@link #setActiveBranch}),
 * fork / switchBranch / merge / close 시 {@link #setActiveBranch}, 접속 종료 시 {@link #clear}.
 *
 * <p>⚠️ 한 {@link State} 를 두 스레드가 나눠 쥐지 않는다. turn 의 worker thread 는 {@link State#fork} 한 사본을
 * {@link #adopt} 한다({@code BranchContextService#forkForTurn}) — 접속 state 를 그대로 넘기면 turn 이 도는 동안 접속이
 * 다른 session·branch 로 옮길 때 turn 의 저장·쓰기 대상도 따라 옮겨 간다. 접속은 turn 이 끝난 뒤
 * {@code BranchContextService#followBranch} 로 turn 이 남긴 branch 를 따른다.
 *
 * <p>setter 호출 시 {@code onBranchChange} listener 자동 호출 — Session 이 wire BranchInfo 송신에 사용.
 */
@Slf4j
public final class ConsoleBranchContext {

    private static final ThreadLocal<State> CTX = new ThreadLocal<>();

    private ConsoleBranchContext() {}

    /** 접속(또는 그 사본을 쥔 turn) 하나의 branch state — 수명 동안 branch·session 이 바뀌므로 record 가 아닌 mutable. */
    public static final class State {
        private Long versionId;
        private String branchName;
        private boolean isMain;
        // 좌표가 DbSource 가 아니라 Universe 인 이유: LayerVersion 이 매달린 곳이 Universe 다. DbSource 로 잡으면
        // 한 Universe 가 DB 소스를 여럿 들 때 소스만 바꿔도 같은 Universe 의 branch 를 남의 것으로 보고 버린다.
        private Long universeId;
        /**
         * 이 connection(브라우저 탭) 의 mode 별 활성 sessionId — 접속이 지금 보고 있는 session 이다.
         * 같은 계정의 다른 접속과 독립이다. turn 은 {@link #fork} 한 사본을 쥐므로 이 map 을 읽고 쓰는 것은 접속
         * 스레드 하나뿐이다.
         */
        private final Map<String, String> sessionIdByMode = new HashMap<>();
        /**
         * "New session" 이 고른 custom memory·skill 선택 — 보는 session 의 것이다(session 을 옮기면 비운다). branch 와 같은
         * 길: 접속이 들고 있다가 첫 turn 이 session 키에 영속한다.
         */
        private CustomContextSelection pendingCustomContext;
        private final Consumer<State> onBranchChange;

        public State(Long universeId, Consumer<State> onBranchChange) {
            this.universeId = universeId;
            this.onBranchChange = onBranchChange;
        }

        public Long versionId() { return versionId; }
        public String branchName() { return branchName; }
        public boolean isMain() { return isMain; }
        public Long universeId() { return universeId; }

        /**
         * turn 이 들고 갈 사본 — 접속은 turn 이 도는 동안 다른 session 을 열고 branch 를 바꾼다. 같은 객체를 나눠 쥐면
         * turn 의 저장·쓰기 대상이 접속을 따라 옮겨 간다. "New session" 이 고른 선택은 사본에도 싣되 여기서 비우지 않는다.
         */
        public State fork(Consumer<State> listener) {
            State copy = new State(universeId, listener);
            copy.versionId = versionId;
            copy.branchName = branchName;
            copy.isMain = isMain;
            copy.sessionIdByMode.putAll(sessionIdByMode);
            // 접속은 비우지 않는다 — turn 은 영속하기 전에 끝날 수 있다(Universe 없음·입력 차단·시작 중 중지·version 없음).
            // 비우면 그 session 의 다음 turn 이 고른 것 대신 Branch 의 켜짐을 싣는다. 한 번 영속되면 turn 은 저장된 값을
            // 먼저 읽으므로 남은 선택은 다시 쓰이지 않는다.
            copy.pendingCustomContext = pendingCustomContext;
            return copy;
        }
    }

    /** Session 시작 시 초기 state 설치. universeId 는 user 가 서 있는 Universe. */
    public static void init(Long universeId, Consumer<State> onBranchChange) {
        CTX.set(new State(universeId, onBranchChange));
    }

    /** 다른 thread (agent worker) 에 state 를 설치 — 접속의 state 가 아니라 {@link State#fork} 한 사본을 넘긴다. */
    public static void adopt(State state) {
        CTX.set(state);
    }

    /** 이 thread 의 state 그 자체 (사본 아님, null 가능) — 다른 thread 에 넘길 때는 {@link State#fork} 한다. */
    public static State snapshot() {
        return CTX.get();
    }

    public static void clear() {
        CTX.remove();
    }

    /**
     * Active branch 갱신 — fork/switch/merge/close 후 호출. listener 자동 trigger.
     */
    public static void setActiveBranch(Long versionId, String branchName) {
        State state = CTX.get();
        if (state == null) {
            log.warn("setActiveBranch called without init — ignoring (versionId={}, branchName={})",
                    versionId, branchName);
            return;
        }
        state.versionId = versionId;
        state.branchName = branchName;
        state.isMain = LayerVersion.MAIN_BRANCH_NAME.equalsIgnoreCase(branchName);
        if (state.onBranchChange != null) {
            try {
                state.onBranchChange.accept(state);
            } catch (Exception e) {
                log.warn("BranchChange listener failed", e);
            }
        }
    }

    /** Active versionId 반환 — tool handler 의 versionId resolve. null 가능 (콘솔 외 호출). */
    public static Long currentVersionId() {
        State state = CTX.get();
        return state == null ? null : state.versionId;
    }

    /** Active branch name 반환. null 가능. */
    public static String currentBranchName() {
        State state = CTX.get();
        return state == null ? null : state.branchName;
    }

    /** Active universeId 반환. null 가능. */
    public static Long currentUniverseId() {
        State state = CTX.get();
        return state == null ? null : state.universeId;
    }

    /** "New session" 이 고른 custom context 선택을 접속에 둔다. {@code null} 은 해제. */
    public static void setPendingCustomContext(CustomContextSelection selection) {
        State state = CTX.get();
        if (state == null) {
            log.warn("setPendingCustomContext called without init — ignoring");
            return;
        }
        state.pendingCustomContext = selection;
    }

    /** 접속이 들고 있던 선택을 꺼내며 비운다 — 한 session 에만 영속돼야 한다. */
    public static CustomContextSelection takePendingCustomContext() {
        State state = CTX.get();
        if (state == null) {
            return null;
        }
        CustomContextSelection pending = state.pendingCustomContext;
        state.pendingCustomContext = null;
        return pending;
    }

    /** 이 접속의 mode 별 활성 sessionId 반환 — connection-owned session 모델. null 가능. */
    public static String currentSessionId(String mode) {
        State state = CTX.get();
        return state == null ? null : state.sessionIdByMode.get(mode);
    }

    /**
     * 이 접속의 mode 별 활성 sessionId 설정. {@code null} 이면 해제(다음 턴에 새 session 발급 — New session).
     * 같은 계정의 다른 접속에는 영향 없다(connection-owned).
     */
    public static void setSessionId(String mode, String sessionId) {
        State state = CTX.get();
        if (state == null) {
            log.warn("setSessionId called without init — ignoring (mode={})", mode);
            return;
        }
        if (sessionId == null) {
            state.sessionIdByMode.remove(mode);
        } else {
            state.sessionIdByMode.put(mode, sessionId);
        }
    }
}
