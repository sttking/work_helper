package com.daquv.quviagent.adapter.claude;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.daquv.quviagent.adapter.process.ProcessSpec;
import com.daquv.quviagent.adapter.process.SessionProcess;
import com.daquv.quviagent.adapter.process.SessionProcessLauncher;

/** 프로세스 대신 {@link FakeSessionProcess} 를 내주고, 무엇을 띄우라고 했는지 적어 둔다. */
final class FakeLauncher implements SessionProcessLauncher {

    final List<ProcessSpec> specs = new CopyOnWriteArrayList<>();
    final List<FakeSessionProcess> processes = new CopyOnWriteArrayList<>();
    private final BlockingQueue<FakeSessionProcess> fresh = new LinkedBlockingQueue<>();

    @Override
    public SessionProcess start(ProcessSpec spec) throws IOException {
        FakeSessionProcess process = new FakeSessionProcess();
        specs.add(spec);
        processes.add(process);
        fresh.add(process);
        return process;
    }

    /** 새로 띄운 프로세스. */
    FakeSessionProcess awaitStarted() throws InterruptedException {
        FakeSessionProcess p = fresh.poll(5, TimeUnit.SECONDS);
        if (p == null) {
            throw new AssertionError("no process was started");
        }
        return p;
    }
}
