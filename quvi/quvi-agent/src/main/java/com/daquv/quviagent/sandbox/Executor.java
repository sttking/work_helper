package com.daquv.quviagent.sandbox;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;

import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.process.SessionProcessLauncher;

/**
 * 샌드박스 단계가 구현하는 실행 — 셸 스크립트 하나를 돌리고, 오케스트레이터의 통로 프로세스를 띄운다. 파일은 여기 없다: 작업 공간은
 * 모든 단계에 있고({@link com.daquv.quviagent.workspace.Workspace}), 단계가 정하는 것은 무엇을 실행할 수 있는가와 누가 격리하는가다.
 *
 * <p>계약: 한 대화의 호출은 서로 다른 스레드에서 와도 된다. 실행기는 작업 공간 밖의 파일을 열지 않고, 쓰기는 작업 공간의
 * {@code outputs/} 아래뿐이다 — 단계가 달라도 이 약속은 같다.
 */
public interface Executor {

    String SHELL_INTERPRETER = "interpreter";
    String SHELL_PROCESS = "process";

    SandboxTier tier();

    /** {@value #SHELL_INTERPRETER}(JVM 안의 셸 해석기) 또는 {@value #SHELL_PROCESS}(진짜 셸). */
    String shell();

    /** 모델이 쓸 수 있는 코드 실행(python 등)이 이 단계에 있는가. */
    boolean codeExecution();

    /**
     * 스크립트 하나를 이 대화의 작업 공간 위에서 돌린다. 스크립트의 실수(문법, 한도 초과, 쓰기 거절)는 던지지 않고 출력의 글과 0 이
     * 아닌 종료 코드가 된다.
     *
     * @throws IOException 작업 공간이나 실행 환경을 열지 못했다 — 메시지는 모델에게 간다
     */
    ExecResult run(ExecRequest request) throws IOException;

    /**
     * 이 대화의 셸이 읽는 파일 하나를 셸과 같은 권한으로 읽는다 — 작업 공간에 오지 않는 것({@code outputs/} 밖에 쓴 파일)까지다.
     *
     * @param path 셸의 작업 디렉토리 기준 상대 경로나 절대 경로
     * @return 그런 일반 파일이 없거나 읽을 수 없으면 빈 값. 자기 파일이 따로 없는 단계는 늘 빈 값이다
     * @throws IOException 샌드박스에 닿지 못했다
     */
    default Optional<SandboxFile> readFile(String userId, String sessionId, String path, long maxBytes) throws IOException {
        return Optional.empty();
    }

    /** 이 대화의 오케스트레이터 통로를 띄우는 곳. 프로세스를 띄우지 못하는 단계(해석기)는 비어 있다. */
    Optional<SessionProcessLauncher> launcher(String userId, String sessionId);

    /**
     * 자기 도구를 쓰는 오케스트레이터(AGH-I30)의 통로를 띄우는 곳 — 그 대화의 컨테이너는 볼륨 전체가 쓰기 가능한 오케스트레이터의 것이다. 통로를
     * 열기 전에 {@code home} 의 로그인 파일과 이 대화의 기록이 컨테이너에 들어가고, 통로가 끝나면 돌아온다(SBX-I12). 그런 컨테이너를 세우지
     * 못하는 단계는 비어 있다.
     */
    default Optional<SessionProcessLauncher> orchestratorLauncher(String userId, String sessionId, OrchestratorHome home) {
        return Optional.empty();
    }

    /**
     * 자기 도구를 쓰는 오케스트레이터의 컨테이너가 지금 서야 할 환경의 표 — 사람이 샌드박스 프로필을 바꾸면 달라진다. 열린 세션이 다른 환경에서
     * 열렸으면 부르는 쪽이 다음 턴 앞에서 다시 연다. 그런 컨테이너가 없으면 빈 글이다.
     */
    default String orchestratorEnvironment(String sessionId) {
        return "";
    }

    /**
     * 새 턴이 서기 전에 작업 공간에서 바뀐 파일(그 사이에 올린 첨부)을 오케스트레이터의 컨테이너에 넣는다 — 채널을 열 때만 넣으면 둘째 턴부터
     * 올린 파일이 닿지 않는다. 던지지 않는다. 그런 컨테이너가 없는 단계는 아무것도 하지 않는다.
     */
    default void prepareOrchestrator(String userId, String sessionId) {
    }

    /**
     * {@link #prepareOrchestrator} 를 턴이 도는 동안에 — {@code outputs/} 는 건드리지 않는다: 거기는 도는 턴이 쓰고 있다. 던지지 않는다.
     */
    default void placeUploads(String userId, String sessionId) {
    }

    /**
     * 자기 도구를 쓰는 오케스트레이터가 컨테이너에 쓴 것을 지금 agent 쪽으로 가져온다 — {@code outputs/} 는 작업 공간으로, 로그인 파일과 이
     * 대화의 기록은 계정의 디렉토리로(SBX-I12). 통로가 닫힐 때만 오면 턴이 끝나도 화면과 도구가 읽는 작업 공간에 파일이 없다. 던지지 않는다 —
     * 가져오지 못하면 다음 기회에 온다. 그런 컨테이너가 없는 단계는 아무것도 하지 않는다.
     *
     * @return {@code outputs/} 에 있지만 나오지 못한 파일 — 오케스트레이터의 셸은 이것을 모르므로 부르는 쪽이 알린다
     */
    default List<NotBrought> syncOrchestrator(String userId, String sessionId) {
        return List.of();
    }

    /**
     * 이 대화의 셸이 이 턴에 쓰는 원격 서버를 모델에게 알리는 시스템 프롬프트의 구획 — 셸에 {@code ssh}·{@code scp} 가 없는 단계와 붙은 것이 없는
     * 대화는 null.
     */
    default String remoteDirsPrompt(String ownerId, String sessionId) {
        return null;
    }

    /**
     * 끝난 턴이 남긴 백그라운드 작업(명령의 프로세스, 서브에이전트)이 이 대화의 샌드박스에서 아직 도는가. 던지지 않는다 — 알 수
     * 없으면 true 다. 프로세스가 없는 단계는 늘 false 다.
     */
    default boolean hasBackgroundWork(String sessionId) {
        return false;
    }

    /**
     * 이 대화의 샌드박스에서 도는 프로세스를 모두 끝낸다 — 파일은 남고, 다음 호출이 빈 샌드박스를 다시 띄운다. 도는 턴이 없을 때 부른다.
     *
     * @throws IOException 끝냈다고 말할 수 없다 — 부른 쪽은 다른 사람의 턴을 시작하지 않는다
     */
    default void endProcesses(String sessionId) throws IOException {
    }

    /**
     * 부른 턴이 끝나도 도는 명령을 띄우고 곧 돌아온다. 끝났는지는 {@link #left} 가 말한다.
     *
     * @param ownerId   작업 공간의 주인
     * @param commandId 부르는 쪽이 정한 이름 — 글자·숫자·{@code -} 만
     * @throws IOException 띄웠다고 말할 수 없다 — 메시지는 모델에게 간다
     */
    default void leave(String ownerId, String sessionId, String commandId, String script) throws IOException {
        throw new SandboxUnavailableException("commands cannot be left running here");
    }

    /**
     * {@link #leave} 로 띄운 명령의 지금. 끝났으면 그것이 쓴 {@code outputs/} 도 작업 공간으로 가져온다.
     *
     * @throws IOException 알 수 없다 — 끝난 것도 사라진 것도 아니다
     */
    default LeftCommand left(String ownerId, String sessionId, String commandId) throws IOException {
        throw new SandboxUnavailableException("commands cannot be left running here");
    }

    /**
     * {@link #leave} 로 띄운 명령을 끝낸다. 없거나 이미 끝났어도 되고, 던지지 않는다.
     *
     * @return 이제 돌지 않으면 true. 샌드박스가 다른 인스턴스에 있거나 답하지 않아 아직 돌 수 있으면 false
     */
    default boolean endLeft(String sessionId, String commandId) {
        return true;
    }

    /** {@link #leave} 로 띄운 명령의 출력이 샌드박스 안에서 놓이는 파일. */
    default String leftOutput(String commandId) {
        return null;
    }

    /** 이 대화의 샌드박스에 이 인스턴스가 닿는가 — 아니면 다른 인스턴스가 살핀다. */
    default boolean reaches(String sessionId) {
        return true;
    }

    /** {@code held} 가 참인 대화의 샌드박스는 유휴로 멈추지 않는다. */
    default void holdWhile(Predicate<String> held) {
    }

    /**
     * 대화의 샌드박스가 다시 떠 그 안에서 돌던 프로세스가 모두 없어졌을 때 부를 것을 정한다. 샌드박스를 바꾸는 잠금 안에서 부르므로
     * 샌드박스를 다시 부르지 않고 곧 돌아와야 한다.
     */
    default void whenEmptied(Consumer<String> emptied) {
    }

    /** 대화가 지워졌다 — 이 단계가 이 대화를 위해 쥔 것을 놓는다. 두 번 불러도 된다. */
    void discard(String userId, String sessionId);
}
