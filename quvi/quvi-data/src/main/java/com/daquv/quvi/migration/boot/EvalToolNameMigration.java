package com.daquv.quvi.migration.boot;

import com.daquv.quvi.service.tool.FormerEvalToolNames;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Agent Test → Eval 로 이름이 바뀐 도구(RunTest → EditEval, Suggest…TestCase → Suggest…EvalCase, MCP App 도구 …)를 저장된 Tool
 * Policy 의 키에 따라 옮긴다 — 표면 이름이 앞에 붙은 키({@code quvi:RunTest})도 도구 이름만 바꾼다. 다 옮기면 끝났다는 표시를 남기고,
 * 그 뒤 기동은 아무것도 읽지 않는다. 지난 개명(ReadAgentTest → ReadEval)에서 옮기지 못한 키도 이 표에 들어 있어 함께 옮겨진다.
 *
 * <p>함정: 안 옮기면 "관리자만" 같은 운영자의 제한이 말없이 풀린다 — 옛 이름의 정책은 새 이름의 도구에 걸리지 않는다. 그래서 옮기지
 * 못하면 기동을 멈춘다.
 *
 * <p>함정: 옛 버전 instance 가 아직 도는 배포에서는 표시가 선 뒤 그 instance 가 옛 이름으로 저장한 정책이 옮겨지지 못한다. 모든
 * instance 를 멈추고 새 버전을 올리면 생기지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EvalToolNameMigration implements ApplicationRunner {

    static final String MARKER_ID = "eval-tool-names";

    private final ToolPolicyService toolPolicyService;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(s -> {
                int rows = toolPolicyService.renameKeys(EvalToolNameMigration::renamed);
                startupCorrections.markDone(MARKER_ID);
                return rows;
            });
            if (moved != null && moved > 0) {
                log.info("[EvalToolName] Tool Policy {}건을 새 도구 이름으로 옮김", moved);
            }
        } catch (RuntimeException e) {
            throw new IllegalStateException("[EvalToolName] Tool Policy 를 새 도구 이름으로 옮기지 못해 기동을 멈춘다", e);
        }
    }

    /** @return 새 키. 옮길 키가 아니면 null */
    static String renamed(String key) {
        // tool 이름에는 ':' 가 들 수 없다 — 마지막 ':' 앞이 표면이다.
        int separator = key.lastIndexOf(ToolPolicyService.SURFACE_SEPARATOR);
        String surface = separator < 0 ? "" : key.substring(0, separator + 1);
        String tool = key.substring(surface.length());
        String now = FormerEvalToolNames.current(tool);
        return now.equals(tool) ? null : surface + now;
    }
}
