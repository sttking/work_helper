package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.document.DocumentFunctionRunner;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.FederationSubstrate;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;

import java.time.Clock;

import static org.mockito.Mockito.mock;

/** {@link DbBrowseService} 하나 위에 세운 {@link AgentSqlService} — 보관한 결과도 문서도 Query Guard 도 없는 배포다. */
public final class AgentSqlServiceFixtures {

    private AgentSqlServiceFixtures() {
    }

    public static AgentSqlService over(DbBrowseService browse) {
        return over(browse, null);
    }

    /** @param gate null 이면 Query Guard 가 없는 배포 */
    public static AgentSqlService over(DbBrowseService browse, QueryGuardGateService gate) {
        return new AgentSqlService(browse, mock(SettingService.class),
                gate == null ? BeanProviders.absent() : BeanProviders.of(gate), mock(FederationQueryExecutor.class),
                mock(FederationSubstrate.class), mock(SqlSourceRouter.class), mock(ReverseCodeMappingApplier.class),
                mock(AccessShapingService.class), mock(DocumentFunctionRunner.class), BeanProviders.absent(), 30,
                Clock.systemUTC());
    }
}
