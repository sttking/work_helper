package com.daquv.quviagent.sandbox;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.LongSupplier;

/**
 * 이 JVM 이 컨테이너를 띄우거나 멈춘 때를 세는 {@link Docker} — 컨테이너의 주소는 어떤 컨테이너가 뜰 때만 주인이 바뀌므로, 읽어 둔
 * 주소가 아직 맞는지를 이 셈이 말한다.
 *
 * <p>계약: 컨테이너를 바꾸는 모든 부름이 같은 인스턴스를 지나야 한다. {@link #stream} 의 한 번짜리 컨테이너는 네트워크가 없어 세지 않는다.
 */
final class ChangeTrackingDocker implements Docker {

    // 여기 없는 명령은 모두 바꾸는 것으로 친다 — 새 명령이 생겨도 낡은 주소를 믿는 쪽으로 틀리지 않는다.
    private static final Set<String> READS = Set.of("ps", "inspect", "volume", "exec");
    // 실패로 끝난 명령(시간 초과·끊긴 접속)은 docker 쪽에서 뒤늦게 컨테이너를 띄울 수 있다.
    static final Duration UNSURE = Duration.ofMinutes(3);

    private final Docker docker;
    private final LongSupplier nanos;
    private long changes;
    private int running;
    private boolean unsure;
    private long unsureSince;

    ChangeTrackingDocker(Docker docker) {
        this(docker, System::nanoTime);
    }

    ChangeTrackingDocker(Docker docker, LongSupplier nanos) {
        this.docker = docker;
        this.nanos = nanos;
    }

    /** 지금까지의 변경 번호. 바꾸는 중이거나 끝났는지 모르는 명령이 있으면 비어 있다 — 그때는 읽어 둔 것을 쓰면 안 된다. */
    synchronized OptionalLong settled() {
        if (unsure && nanos.getAsLong() - unsureSince >= UNSURE.toNanos()) {
            unsure = false;
            changes++;
        }
        return running > 0 || unsure ? OptionalLong.empty() : OptionalLong.of(changes);
    }

    @Override
    public DockerResult run(List<String> args, Duration timeout) throws IOException {
        if (READS.contains(args.get(0))) {
            return docker.run(args, timeout);
        }
        begin();
        boolean sure = false;
        try {
            DockerResult result = docker.run(args, timeout);
            sure = result.ok();
            return result;
        } finally {
            end(sure);
        }
    }

    private synchronized void begin() {
        running++;
        changes++;
    }

    private synchronized void end(boolean sure) {
        running--;
        if (!sure) {
            unsure = true;
            unsureSince = nanos.getAsLong();
        }
    }

    @Override
    public DockerResult exec(List<String> args, String stdin, Duration timeout, int maxOutputChars) throws IOException {
        return docker.exec(args, stdin, timeout, maxOutputChars);
    }

    @Override
    public DockerResult stream(List<String> args, InputStream stdin, OutputStream stdout, Duration timeout)
            throws IOException {
        return docker.stream(args, stdin, stdout, timeout);
    }

    @Override
    public Map<String, String> clientEnv() {
        return docker.clientEnv();
    }
}
