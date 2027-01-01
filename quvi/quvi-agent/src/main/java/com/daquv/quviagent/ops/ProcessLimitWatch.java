package com.daquv.quviagent.ops;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.springframework.scheduling.annotation.Scheduled;

import com.daquv.quviagent.ops.ProcessLimits.Level;
import com.daquv.quviagent.ops.ProcessLimits.Usage;

import lombok.extern.slf4j.Slf4j;

/** 프로세스·스레드가 한도에 가까워지면 로그에 남긴다 — GetAgentLog 가 읽는 줄이다. 단계가 오르면 바로, 그대로면 가끔 다시 적는다. */
@Slf4j
class ProcessLimitWatch {

    static final Duration REPEAT = Duration.ofMinutes(10);

    private final ProcessLimits limits;
    private final Clock clock;
    private Level told = Level.OK;
    private Instant toldAt = Instant.EPOCH;

    ProcessLimitWatch(ProcessLimits limits, Clock clock) {
        this.limits = limits;
        this.clock = clock;
    }

    @Scheduled(initialDelayString = "${quvi.agent.ops.process-watch-ms:60000}",
            fixedDelayString = "${quvi.agent.ops.process-watch-ms:60000}")
    synchronized void look() {
        Usage usage = limits.usage().orElse(null);
        if (usage == null) {
            return;
        }
        Level level = usage.level();
        Instant now = clock.instant();
        if (level == Level.OK) {
            if (told != Level.OK) {
                log.info("[process-limit] back to {} of {} processes and threads", usage.used(), usage.limit());
            }
            told = level;
            return;
        }
        if (level.compareTo(told) <= 0 && now.isBefore(toldAt.plus(REPEAT))) {
            return;
        }
        told = level;
        toldAt = now;
        String zombies = limits.zombies().map(z -> z.count() + " " + z.byName()).orElse("unread");
        String line = "[process-limit] {} — {} of {} processes and threads in use ({}%), JVM threads {}, zombies {}. "
                + "At the limit no thread or command can start and conversations stop opening";
        Object[] values = {level.wire(), usage.used(), usage.limit(), usage.percent(), limits.jvmThreads(), zombies};
        if (level == Level.CRITICAL) {
            log.error(line, values);
        } else {
            log.warn(line, values);
        }
    }
}
