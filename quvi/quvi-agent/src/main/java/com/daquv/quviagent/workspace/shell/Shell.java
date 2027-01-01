package com.daquv.quviagent.workspace.shell;

import java.util.Map;
import java.util.concurrent.ConcurrentSkipListMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 작업 공간 하나만 보는 bash 부분집합 해석기. OS 프로세스를 띄우지 않고, 네트워크·환경 변수·작업 공간 밖 경로에 닿지
 * 않는다 — 컨테이너 격리가 없으니 이 해석기 자체가 격리다. 모든 파일 접근은 {@link ShellFs}, 모든 반복과 쓰기는
 * {@link ShellLimits} 를 지난다.
 *
 * <p>agent 의 실수(문법, 없는 명령, 한도 초과, 쓰기 거절)는 출력의 글과 0 이 아닌 종료 코드가 된다 — run 은 던지지 않는다.
 * run 은 호출마다 상태(cwd 등)를 새로 만들어 여러 스레드에서 불러도 된다.
 */
public final class Shell {

    private static final Logger log = LoggerFactory.getLogger(Shell.class);

    private final ShellFs fs;
    private final ShellLimits limits;
    private final Map<String, ShellCommand> commands = new ConcurrentSkipListMap<>();

    public Shell(ShellFs fs, ShellLimits limits) {
        this.fs = fs;
        this.limits = limits;
        ShellBuiltins.registerAll(commands);
    }

    /** 같은 이름의 내장 명령을 덮어쓴다. */
    public Shell register(String name, ShellCommand command) {
        if (name.isEmpty() || !name.matches("[A-Za-z0-9_.-]+") || name.equals("cd") || name.equals("exit")) {
            throw new IllegalArgumentException("invalid shell command name: " + name);
        }
        commands.put(name, command);
        return this;
    }

    public ShellResult run(String script) {
        ShellBudget budget = new ShellBudget(limits);
        ShellSink.Terminal terminal = new ShellSink.Terminal(limits.maxOutputChars(), budget);
        String abort = null;
        int status;
        try {
            ShellAst.Script parsed = ShellParser.parse(script == null ? "" : script);
            status = new ShellInterpreter(new BudgetedShellFs(fs, budget), budget, commands, terminal).run(parsed);
        } catch (ShellError e) {
            abort = "bash: " + e.getMessage();
            status = e.status();
        } catch (ShellLimitException e) {
            abort = e.getMessage();
            status = e.status();
        } catch (StackOverflowError e) {
            abort = "bash: nested too deeply for this shell — simplify it";
            status = 2;
        } catch (RuntimeException e) {
            log.warn("shell run failed", e);
            abort = "bash: internal error (" + e.getClass().getSimpleName() + ")";
            status = 1;
        }
        return terminal.result(abort, status);
    }
}
