package com.daquv.quviagent.settings;

import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.coordination.LeaseService;

import lombok.extern.slf4j.Slf4j;

/**
 * 옛 quvi 가 돌던 DB 에서 quring 이 처음 뜰 때 옛 설정을 걸음 순서대로 한 번 옮긴다(LLM-I27) — LLM 등록, 모델 선택 제한, MCP Server,
 * 채팅 화면 문구. 모든 기동 실행기(Group 의 첫 기동 포함)가 끝난 뒤에 돈다 — 모델 선택 제한은 Group 이 있어야 옮길 수 있다.
 *
 * <p>불변식: 걸음마다 표시가 서고, 모든 걸음에 표시가 서면 배포 표시가 서서 그 뒤로는 다시 돌지 않는다. 한 걸음이라도 옮기지 못했으면 그
 * 걸음만 표시 없이 남아 다음 기동에 이어서 한다 — 이미 옮긴 것은 건드리지 않는다. 인스턴스가 여럿이면 lease 를 쥔 하나만 돌고 나머지는
 * 기다리지 않는다. 한 걸음이 실패해도 기동은 막지 않는다.
 */
@Slf4j
@Component
public class EarlierSettingsFirstStart {

    static final String ACTOR = "first-start";
    static final String MARK = "settings.firstImport";
    private static final String LEASE = "earlier-settings-first-import";
    private static final long LEASE_SECONDS = 1800;

    private final List<EarlierSettingStep> steps;
    private final DeploymentMarks marks;
    private final ObjectProvider<LeaseService> leases;
    private final boolean background;

    // 시험은 background 를 꺼서 컨텍스트가 뜨는 동안 끝내게 한다 — 시험이 자기 DB 를 채우는 동안 따로 도는 걸음이 끼어들지 않게.
    EarlierSettingsFirstStart(List<EarlierSettingStep> steps, DeploymentMarks marks, ObjectProvider<LeaseService> leases,
                              @Value("${quvi.agent.earlier-settings.background:true}") boolean background) {
        this.steps = steps;
        this.marks = marks;
        this.leases = leases;
        this.background = background;
    }

    @EventListener(ApplicationReadyEvent.class)
    void onReady() {
        if (marks.has(MARK)) {
            return;
        }
        if (!background) {
            startUnderLease();
            return;
        }
        // 따로 돈다 — 서버에 닿는 MCP 등록이 느려도 시작과 준비 상태를 늦추지 않는다. LLM 등록이 가장 먼저라 첫 대화 전에 선다.
        Thread worker = new Thread(this::startUnderLease, "earlier-settings-first-start");
        worker.setDaemon(true);
        worker.start();
    }

    void startUnderLease() {
        LeaseService lease = leases.getIfAvailable();
        if (lease == null) {
            startOnce();
        } else if (!lease.runExclusive(LEASE, LEASE_SECONDS, this::startOnce)) {
            log.info("[earlier-settings] another instance is moving the earlier settings");
        }
    }

    /** @return 아직 표시가 서지 않은 걸음 수 — 이미 다 돌았으면 0 */
    public int startOnce() {
        if (marks.has(MARK)) {
            return 0;
        }
        int open = 0;
        for (EarlierSettingStep step : steps) {
            String mark = EarlierSettingStep.markOf(step.key());
            if (marks.has(mark)) {
                continue;
            }
            if (!runStep(step)) {
                open++;
                continue;
            }
            marks.mark(mark, ACTOR);
        }
        if (open == 0) {
            marks.mark(MARK, ACTOR);
        } else {
            log.warn("[earlier-settings] {} step(s) did not finish; they continue at the next start", open);
        }
        return open;
    }

    // 메시지는 싣지 않는다 — 예외의 글에 값이 실릴 수 있다.
    private boolean runStep(EarlierSettingStep step) {
        try {
            return step.run();
        } catch (DataAccessException e) {
            log.warn("[earlier-settings] step {} could not read or write the database; it tries again at the next"
                    + " start: {}", step.key(), e.getClass().getSimpleName());
        } catch (RuntimeException e) {
            log.warn("[earlier-settings] step {} failed; it tries again at the next start: {}", step.key(),
                    e.getClass().getSimpleName());
        }
        return false;
    }
}
