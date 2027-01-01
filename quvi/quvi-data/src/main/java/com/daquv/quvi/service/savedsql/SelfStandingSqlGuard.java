package com.daquv.quvi.service.savedsql;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.federation.LoadName;
import com.daquv.quvi.service.federation.federationsql.StatementSplitter;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sl.manifest.SemanticNames;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Locale;
import java.util.Set;

/**
 * 저장해 두고 나중에 혼자 다시 실행할 SQL 은 자립 문장이어야 한다 — 같은 turn 의 extraction 이 load 해 둔 표를 읽는
 * assembly SQL 은 그 turn 밖에서 그 표가 없어 실행되지 않는다. 그런 SQL 은 저장 시점에 거부한다. Saved SQL 을 만드는 길
 * (보고서 데이터셋·Data Endpoint·SQL 저장) 모두 이 판정 하나를 지난다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SelfStandingSqlGuard {

    private static final String REMEDY = "답변에서 보고서 데이터셋으로 저장하면 그 turn 의 Extraction SQL 이 CTE 로 함께 들어간"
            + " 한 문장(Federation SQL)으로 저장됩니다. 직접 쓰려면 DB Source 마다 CTE 를 하나씩 두고 바깥 SELECT 는 그 CTE"
            + " 이름만 읽게 쓰세요.";

    private final Nl2sqlResultStorageService resultStorage;
    private final SemanticService semanticService;

    /**
     * turn 을 모르거나 사람이 고친 SQL 처럼 그 turn 의 어느 문장과도 같지 않으면 막지 않는다 — 판정 근거가 없다.
     *
     * @param userId      저장하는 사람 — 그 Universe 의 main Version 의 semantic table 이름은 적재 이름이 아니다.
     * @param sourceIndex 그 SQL 이 나온 항목 번호. null 이면 그 turn 의 의존 문장 전부와 대조한다.
     */
    public void requireSelfStanding(String userId, String workflowId, Integer sourceIndex, String sql) {
        Set<String> loaded = loadedNamesRead(userId, sql);
        if (!loaded.isEmpty()) {
            throw new BusinessException(ExceptionMessage.SQL_NOT_SELF_STANDING,
                    "이 SQL 은 대화 turn 안에서 불러 둔 표(" + String.join(", ", loaded) + ")를 읽습니다."
                            + " 그 표는 그 turn 밖에 없어 다시 실행할 수 없습니다 — " + REMEDY);
        }
        if (workflowId == null || workflowId.isBlank() || sql == null || sql.isBlank()) {
            return;
        }
        Set<Integer> dependent = resultStorage.readDependentStatements(workflowId);
        if (dependent.isEmpty() || (sourceIndex != null && !dependent.contains(sourceIndex))) {
            return;
        }
        String target = normalize(sql);
        // 화면이 보여 준 것은 실행문일 수도, 셰이핑 전 본문일 수도 있다 — 둘 다와 대조한다.
        Map<Integer, String> executed = resultStorage.readStatements(workflowId);
        Map<Integer, String> canonical = resultStorage.readCanonicalStatements(workflowId);
        for (int index : dependent) {
            if (sourceIndex != null && sourceIndex != index) {
                continue;
            }
            if (sameAs(executed.get(index), target) || sameAs(canonical.get(index), target)) {
                throw new BusinessException(ExceptionMessage.SQL_NOT_SELF_STANDING,
                        "이 SQL 은 같은 turn 안에서 먼저 불러 둔 데이터를 읽습니다."
                                + " 그 데이터는 그 turn 밖에 없어, 저장해 두고 다시 실행할 수 없습니다 — " + REMEDY);
            }
        }
    }

    /** 문장이 적재 이름의 꼴로 읽는 이름 — semantic table 이름인지는 가리지 않은 후보다. 문장 안의 CTE 로 정의한 이름은 빠진다. */
    public static Set<String> loadShapedNamesRead(String sql) {
        return StatementSplitter.namesRead(sql, LoadName::looksLoaded);
    }

    /** 문장이 읽는 적재 표 이름 — 문장 안의 CTE 로 정의한 이름은 빠진다(대화 답을 한 문장으로 다시 쓰면 적재 이름이 CTE 이름이 된다). */
    public Set<String> loadedNamesRead(String userId, String sql) {
        if (loadShapedNamesRead(sql).isEmpty()) {
            return Set.of();
        }
        // 적재 이름의 꼴이어도 그 Version 의 semantic table 이름(논리·물리)이면 적재 표가 아니다 — 두 이름공간은 따로다(FED-I7).
        // 실행 경로와 같은 판정이다. 사전을 못 읽으면 막는 쪽으로 둔다 — 저장은 되돌리기 어렵고, 꼴 판정이 이전 동작이다.
        SemanticNames names = semanticNames(userId);
        return StatementSplitter.namesRead(sql, name -> LoadName.looksLoaded(name) && names.table(name) == null);
    }

    private SemanticNames semanticNames(String userId) {
        if (userId == null || semanticService == null) {
            return SemanticNames.EMPTY;
        }
        try {
            return SemanticNames.of(new SemanticLayerLoader(userId, semanticService).loadSemanticLayer());
        } catch (Exception e) {
            log.warn("자립 판정용 manifest 읽기 실패 (빈 사전) - {}", e.toString());
            return SemanticNames.EMPTY;
        }
    }

    private static boolean sameAs(String statement, String target) {
        return statement != null && target.equals(normalize(statement));
    }

    private static String normalize(String sql) {
        String s = sql.trim().replaceAll("\\s+", " ");
        while (s.endsWith(";")) {
            s = s.substring(0, s.length() - 1).trim();
        }
        return s.toLowerCase(Locale.ROOT);
    }
}
