package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.savedsql.ParameterOrigin;
import com.daquv.quvi.dto.savedsql.SavedSqlBindingSaveRequest;
import com.daquv.quvi.dto.savedsql.SavedSqlBindingSaveResponse;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.savedsql.FormatFieldResolver;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.federation.federationsql.SequenceComposer;
import com.daquv.quvi.service.mcp.server.McpDataEndpointService;
import com.daquv.quvi.service.mcp.server.McpDataEndpointStore.Endpoint;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 데이터셋의 Saved SQL 자리는 선언에서만 온다. Data Endpoint 에서 온 데이터셋은 그 endpoint 의 템플릿과
 * 파라미터(목록 포함)를 복사하고, 사람이 고친 데이터셋은 그 템플릿과 선언으로 만들며 chip 의 문장은 기본값으로 채운 문장이 된다.
 * 선언이 템플릿과 맞지 않으면 저장이 거절된다. 선언이 없으면 — 파라미터를 하나도 선언하지 않은 endpoint 의 데이터셋도 — 문장
 * 그대로 고정으로 저장되고, 리터럴에서 자리를 짐작하지 않는다.
 *
 * Rule: CR-I2, CR-C4, CR-C37
 */
@ExtendWith(MockitoExtension.class)
class SavedSqlDeclarationTest {

    private static final String TEMPLATE =
            "SELECT 지점명, SUM(잔액) FROM loan WHERE 지점코드 = '{{branch}}' AND 기준일 = '{{base}}' GROUP BY 지점명";
    private static final String FIELDS = "[{\"fieldName\":\"branch\",\"type\":\"STRING_ENUM\",\"originalValue\":\"0101\","
            + "\"values\":[\"0101\",\"0102\"]},{\"fieldName\":\"base\",\"type\":\"DATE\",\"originalValue\":\"20261031\"}]";
    private static final String BOUND =
            "SELECT 지점명, SUM(잔액) FROM loan WHERE 지점코드 = '0101' AND 기준일 = '20261031' GROUP BY 지점명";

    @Mock private SavedSqlBindingService savedSqlBindingService;
    @Mock private ReportDatasetSource reportDatasetSource;
    @Mock private ObjectProvider<McpDataEndpointService> dataEndpoints;
    @Mock private McpDataEndpointService endpointService;

    private final List<SavedSqlBindingSaveRequest> saved = new ArrayList<>();
    private ReportSavedSqlCoordinator coordinator;

    @BeforeEach
    void setUp() {
        ObjectMapper mapper = new ObjectMapper();
        coordinator = new ReportSavedSqlCoordinator(savedSqlBindingService, reportDatasetSource,
                new FormatFieldResolver(mapper), mapper, dataEndpoints, mock(SequenceComposer.class),
                mock(Nl2sqlResultStorageService.class));
        lenient().when(savedSqlBindingService.save(any(SavedSqlBindingSaveRequest.class), anyString())).thenAnswer(inv -> {
            saved.add(inv.getArgument(0));
            return new SavedSqlBindingSaveResponse(500L, null, null);
        });
    }

    @Test
    void a_dataset_from_a_data_endpoint_copies_its_template_and_parameters() {
        when(dataEndpoints.getIfAvailable()).thenReturn(endpointService);
        when(endpointService.find("u1", "endpoint-1"))
                .thenReturn(Optional.of(new Endpoint("endpoint-1", "u1", "지점 잔액", null, null, 77L, null, null)));
        when(savedSqlBindingService.endpointSql(77L, "u1"))
                .thenReturn(Optional.of(new SavedSqlBindingService.EndpointSql(77L, TEMPLATE, FIELDS, 3L, 1L)));
        DatasetInfo ds = dataset(BOUND);
        ds.setEndpointId("endpoint-1");

        Long id = coordinator.createFor(ds, "u1").join();

        assertThat(id).isEqualTo(500L);
        assertThat(saved).singleElement().satisfies(req -> {
            assertThat(req.getSqlTemplate()).isEqualTo(TEMPLATE);
            assertThat(req.getFormatFieldsJson()).isEqualTo(FIELDS);
            assertThat(req.getOriginalSql()).isEqualTo(BOUND);
            assertThat(req.getUniverseSourceId()).isEqualTo(3L);
            assertThat(req.getParameterOrigin()).isEqualTo(ParameterOrigin.DATA_ENDPOINT);
        });
        assertThat(ds.getEndpointId()).isNull();
    }

    @Test
    void a_dataset_from_a_data_endpoint_that_declares_nothing_is_saved_as_the_drafts_statement_fixed() {
        // endpoint 는 초안이 열린 뒤에 고쳐졌다 — 저장은 초안이 보여 준 문장을 남긴다.
        String changed = BOUND.replace("'0101'", "'0102'");
        when(dataEndpoints.getIfAvailable()).thenReturn(endpointService);
        when(endpointService.find("u1", "endpoint-2"))
                .thenReturn(Optional.of(new Endpoint("endpoint-2", "u1", "월별 잔액", null, null, 78L, null, null)));
        when(savedSqlBindingService.endpointSql(78L, "u1"))
                .thenReturn(Optional.of(new SavedSqlBindingService.EndpointSql(78L, changed, "[]", 3L, 1L)));
        DatasetInfo ds = dataset(BOUND);
        ds.setEndpointId("endpoint-2");

        Long id = coordinator.createFor(ds, "u1").join();

        assertThat(id).isEqualTo(500L);
        assertThat(saved).singleElement().satisfies(req -> {
            assertThat(req.getSqlTemplate()).isEqualTo(BOUND);
            assertThat(req.getOriginalSql()).isEqualTo(BOUND);
            assertThat(req.getFormatFieldsJson()).isEqualTo("[]");
            assertThat(req.getUniverseSourceId()).isEqualTo(3L);
            assertThat(req.getParameterOrigin()).isNull();
        });
        assertThat(ds.getSqlQuery()).isEqualTo(BOUND);
        assertThat(ds.getEndpointId()).isNull();
    }

    @Test
    void a_dataset_with_no_declaration_is_saved_as_its_statement_without_guessing_places() {
        when(reportDatasetSource.forSave(BOUND, "u1", null, null, null)).thenReturn(3L);

        coordinator.createFor(dataset(BOUND), "u1").join();

        assertThat(saved).singleElement().satisfies(req -> {
            assertThat(req.getSqlTemplate()).isEqualTo(BOUND);
            assertThat(req.getOriginalSql()).isEqualTo(BOUND);
            assertThat(req.getFormatFieldsJson()).isEqualTo("[]");
            assertThat(req.getUniverseSourceId()).isEqualTo(3L);
        });
    }

    @Test
    void a_dataset_from_a_data_endpoint_with_an_undeclared_server_place_is_copied() {
        String relative = "SELECT 지점명, SUM(잔액) FROM loan WHERE 기준월 = '{{this_month}}' GROUP BY 지점명";
        when(dataEndpoints.getIfAvailable()).thenReturn(endpointService);
        when(endpointService.find("u1", "endpoint-3"))
                .thenReturn(Optional.of(new Endpoint("endpoint-3", "u1", "이번 달 잔액", null, null, 79L, null, null)));
        when(savedSqlBindingService.endpointSql(79L, "u1"))
                .thenReturn(Optional.of(new SavedSqlBindingService.EndpointSql(79L, relative, "[]", 3L, 1L)));
        DatasetInfo ds = dataset(relative.replace("{{this_month}}", "202611"));
        ds.setEndpointId("endpoint-3");

        Long id = coordinator.createFor(ds, "u1").join();

        assertThat(id).isEqualTo(500L);
        assertThat(saved).singleElement().satisfies(req -> {
            assertThat(req.getSqlTemplate()).isEqualTo(relative);
            assertThat(req.getParameterOrigin()).isEqualTo(ParameterOrigin.DATA_ENDPOINT);
        });
    }

    @Test
    void a_dataset_a_person_declared_is_saved_from_the_declaration_with_its_default_filled_statement() {
        DatasetInfo ds = dataset("SELECT 1");
        ds.setSqlTemplate(TEMPLATE);
        ds.setParametersJson("[{\"name\":\"branch\",\"type\":\"STRING_ENUM\",\"values\":[\"0101\",\"0102\"],"
                + "\"default\":\"0101\"},{\"name\":\"base\",\"type\":\"DATE\",\"default\":\"20261031\"}]");

        coordinator.createFor(ds, "u1").join();

        assertThat(saved).singleElement().satisfies(req -> {
            assertThat(req.getSqlTemplate()).isEqualTo(TEMPLATE);
            assertThat(req.getFormatFieldsJson()).contains("\"STRING_ENUM\"").contains("\"0102\"");
            assertThat(req.getOriginalSql()).isEqualTo(BOUND);
            assertThat(req.getParameterOrigin()).isEqualTo(ParameterOrigin.PERSON);
        });
        assertThat(ds.getSqlQuery()).isEqualTo(BOUND);
        assertThat(ds.getSqlTemplate()).isNull();
        assertThat(ds.getParametersJson()).isNull();
    }

    @Test
    void a_declaration_that_does_not_match_the_template_refuses_the_save() {
        DatasetInfo ds = dataset("SELECT 1");
        ds.setSqlTemplate(TEMPLATE);
        ds.setParametersJson("[{\"name\":\"branch\",\"type\":\"STRING_ENUM\",\"values\":[\"0101\"],\"default\":\"0101\"}]");

        assertThatThrownBy(() -> coordinator.createFor(ds, "u1"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("{{base}}");
        assertThat(saved).isEmpty();
    }

    @Test
    void a_declaration_on_a_dataset_whose_saved_sql_still_matches_makes_it_again_from_the_declaration() {
        DatasetInfo ds = dataset(BOUND);
        ds.setBookmarkId(225L);
        ds.setSqlTemplate(TEMPLATE);
        ds.setParametersJson("[{\"name\":\"branch\",\"type\":\"STRING_ENUM\",\"values\":[\"0101\",\"0102\"],"
                + "\"default\":\"0101\"},{\"name\":\"base\",\"type\":\"DATE\",\"default\":\"20261031\"}]");

        ReportSavedSqlCoordinator.Trail trail = coordinator.coordinateForUpdate(new ArrayList<>(List.of(ds)), "u1").join();

        assertThat(saved).singleElement().satisfies(req -> {
            assertThat(req.getSqlTemplate()).isEqualTo(TEMPLATE);
            assertThat(req.getFormatFieldsJson()).contains("\"0102\"");
            assertThat(req.getParameterOrigin()).isEqualTo(ParameterOrigin.PERSON);
        });
        assertThat(ds.getBookmarkId()).isEqualTo(500L);
        assertThat(trail.abandoned()).containsExactly(225L);
    }

    @Test
    void a_declaration_is_read_from_the_screen_but_never_written_into_the_stored_dataset_list() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        DatasetInfo ds = dataset(BOUND);
        ds.setFromAttachment(true);
        ds.setEndpointId("endpoint-1");
        ds.setSqlTemplate(TEMPLATE);
        ds.setParametersJson("[]");

        String stored = mapper.writeValueAsString(List.of(ds));

        assertThat(stored).doesNotContain("endpointId").doesNotContain("sqlTemplate").doesNotContain("parametersJson");
        DatasetInfo sent = mapper.readValue(
                "{\"sqlQuery\":\"SELECT 1\",\"endpointId\":\"endpoint-1\",\"sqlTemplate\":\"SELECT 1\","
                        + "\"parametersJson\":\"[]\"}", DatasetInfo.class);
        assertThat(sent.getEndpointId()).isEqualTo("endpoint-1");
        assertThat(sent.getSqlTemplate()).isEqualTo("SELECT 1");
        assertThat(sent.getParametersJson()).isEqualTo("[]");
    }

    private static DatasetInfo dataset(String sql) {
        DatasetInfo ds = new DatasetInfo();
        ds.setSqlQuery(sql);
        ds.setUserQuestion("지점 잔액");
        return ds;
    }
}
