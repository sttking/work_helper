package com.daquv.quvi.service.sql.access;

import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.ExecutionUniverseResolver;
import com.daquv.quvi.service.sql.SqlServiceFactory;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/**
 * 테스트가 손으로 세우는 {@link AccessShapingService} — 규칙 조각의 subquery 가 다른 DB Source 를 짚는지는
 * 판정하지 않고 늘 실행 대상과 같은 소스라고 답하는 locator 를 꽂는다.
 *
 * <p>서비스에는 locator 가 없을 때의 지름길이 없다 — 같은 소스로 보는 것은 여기서 고른 답이지 서비스가
 * 빈 협력자를 보고 내리는 판단이 아니다. 다른 소스 판정이 관심사인 테스트는 실제 {@link AccessRuleSourceLocator} 를 쓴다.
 */
public final class AccessShapingFixtures {

    private AccessShapingFixtures() {
    }

    /** 셰이퍼를 호출자가 넘기는 경로({@code shape})만 쓰는 테스트용 — 연결로 셰이퍼를 푸는 협력자는 없다. */
    public static AccessShapingService sameSource() {
        return sameSource(null, null, null, mock(ExecutionUniverseResolver.class));
    }

    public static AccessShapingService sameSource(SqlServiceFactory sqlServiceFactory,
            SlVersionService slVersionService, SemanticService semanticService,
            ExecutionUniverseResolver universeResolver) {
        return new AccessShapingService(sqlServiceFactory, slVersionService, semanticService, universeResolver,
                sameSourceLocator());
    }

    public static AccessRuleSourceLocator sameSourceLocator() {
        AccessRuleSourceLocator locator = mock(AccessRuleSourceLocator.class);
        lenient().when(locator.forTarget(any(), any(), any())).thenReturn(AccessRuleSources.SAME_SOURCE);
        return locator;
    }
}
