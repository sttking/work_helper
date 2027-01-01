package com.daquv.quviagent.sandbox;

import java.io.IOException;
import java.util.Optional;

import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.process.SessionProcessLauncher;
import com.daquv.quviagent.workspace.Workspace;
import com.daquv.quviagent.workspace.shell.Shell;
import com.daquv.quviagent.workspace.shell.ShellResult;

/** 단계 0 — JVM 안의 셸 해석기. 프로세스·컨테이너가 없어 해석기의 한도가 곧 격리다. 의존하는 것은 작업 공간뿐이다. */
public final class InterpreterExecutor implements Executor {

    private final Workspace files;

    public InterpreterExecutor(Workspace files) {
        this.files = files;
    }

    @Override
    public SandboxTier tier() {
        return SandboxTier.TIER_0;
    }

    @Override
    public String shell() {
        return SHELL_INTERPRETER;
    }

    @Override
    public boolean codeExecution() {
        return false;
    }

    @Override
    public ExecResult run(ExecRequest request) throws IOException {
        Shell shell = new Shell(files.open(request.userId(), request.sessionId()), request.limits());
        request.commands().forEach(shell::register);
        ShellResult result = shell.run(request.script());
        return new ExecResult(result.output(), result.exitCode(), result.outputChars(), result.truncated());
    }

    @Override
    public Optional<SessionProcessLauncher> launcher(String userId, String sessionId) {
        return Optional.empty();
    }

    @Override
    public void discard(String userId, String sessionId) {
    }
}
