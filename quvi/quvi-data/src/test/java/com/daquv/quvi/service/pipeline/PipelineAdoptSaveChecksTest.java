package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Child;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.HttpSource;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.SchemaChangePolicy;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineObjectKind;
import com.daquv.quvi.dto.pipeline.PipelineSaveRequest;
import com.daquv.quvi.dto.pipeline.PipelineSourceKind;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.PipelineObject;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.PipelineObjectRepository;
import com.daquv.quvi.repository.PipelineRepository;
import com.daquv.quvi.service.sql.PipelineTargetConnection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.ConnectionCallback;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * invariant — 저장은 이어받은(adopt) Stream 의 자식 테이블을 거절한다. 대상을 읽을 수 있으면, 표시 없는 Stream 이 QUVI 가 만들지
 * 않은 테이블을 가리킬 때 그 테이블과 표시가 길임을 말하며 거절하고, 이어받은 Stream 의 정의 칸이 테이블에 없고 schema change
 * policy 가 stop 이면 그 칸을 말하며 거절한다. 대상을 읽지 못하면 그 둘로 거절하지 않는다 — 실행이 다시 본다. 저장된 정의에서
 * 이어받은 테이블을 표시 없는 Stream 이 싣게 되는 저장은 거절한다 — 다음 실행이 그 테이블을 바꿔 끼워 세대로 밀기 때문이다.
 * Rule: DP-C3
 */
class PipelineAdoptSaveChecksTest {

    private static final long TARGET = 5L;
    private static final List<Column> COLUMNS = List.of(
            Column.of("code", NeutralType.TEXT, 20, null, null, null, null),
            Column.of("region", NeutralType.TEXT, 10, null, null, null, null));

    private final PipelineRepository pipelines = mock(PipelineRepository.class);
    private final PipelineObjectRepository objects = mock(PipelineObjectRepository.class);
    private final DbSourceRepository dbSources = mock(DbSourceRepository.class);
    private final PipelineTargetConnection targets = mock(PipelineTargetConnection.class);
    private final PipelineDefinitionStore store = mock(PipelineDefinitionStore.class);
    private final PipelineService service = new PipelineService(pipelines, null, null, null, objects, dbSources, null,
            store, null, null, targets, null, null, null, null, null, null, null, null);
    private final List<PipelineObject> listed = new ArrayList<>();
    private Connection conn;

    @BeforeEach
    void target() throws SQLException {
        conn = DriverManager.getConnection("jdbc:h2:mem:pc" + UUID.randomUUID().toString().replace("-", "")
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE");
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE sales (code VARCHAR(40), amount DECIMAL(10,2))");
        }
        when(dbSources.findById(TARGET)).thenReturn(Optional.of(DbSource.builder().id(TARGET).dbType(DbType.POSTGRESQL)
                .connectionType(ConnectionType.JDBC).writesEnabled(true).build()));
        when(pipelines.findByTargetDbSourceId(TARGET)).thenReturn(List.of());
        when(objects.findByDbSourceIdAndKind(TARGET, PipelineObjectKind.TABLE)).thenReturn(listed);
        when(targets.inTarget(any(), any(), any())).thenAnswer(inv ->
                inv.<ConnectionCallback<?>>getArgument(2).doInConnection(conn));
    }

    @AfterEach
    void close() throws SQLException {
        conn.close();
    }

    @Test
    void anAdoptedStreamWithAChildTableIsRefused() {
        Stream s = stream(true, SchemaChangePolicy.WIDEN, List.of(new Child("items", "sales_item",
                List.of(Column.of("sku", NeutralType.TEXT, 10, null, null, null, null)), null)), List.of("code"));

        assertThatThrownBy(() -> service.validate(request(s), null)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("자식 테이블");
    }

    @Test
    void anUnmarkedStreamOnATableQuviDidNotCreateIsRefusedNamingTheMark() {
        assertThatThrownBy(() -> service.validate(request(stream(false, SchemaChangePolicy.WIDEN, null, null)), null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("sales").hasMessageContaining("adoptTable");

        assertThat(service.validate(request(stream(true, SchemaChangePolicy.WIDEN, null, null)), null)).isNotNull();
    }

    @Test
    void aTableAlreadyListedNeedsNoMark() {
        listed.add(PipelineObject.builder().dbSourceId(TARGET).kind(PipelineObjectKind.TABLE).objectName("sales")
                .build());

        assertThat(service.validate(request(stream(false, SchemaChangePolicy.STOP, null, null)), null)).isNotNull();
    }

    @Test
    void anAdoptedStreamUnderStopIsRefusedNamingTheColumnsTheTableLacks() {
        assertThatThrownBy(() -> service.validate(request(stream(true, SchemaChangePolicy.STOP, null, null)), null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("region").hasMessageNotContaining("code");
    }

    @Test
    void aTargetThatCannotBeReadDoesNotRefuse() {
        doThrow(new CannotGetJdbcConnectionException("down")).when(targets).inTarget(any(), any(), any());

        assertThat(service.validate(request(stream(false, SchemaChangePolicy.STOP, null, null)), null)).isNotNull();
        assertThat(service.validate(request(stream(true, SchemaChangePolicy.STOP, null, null)), null)).isNotNull();
    }

    @Test
    void takingTheMarkOffAnAdoptedTableIsRefusedSayingHowToLetItGo() {
        listed.add(PipelineObject.builder().dbSourceId(TARGET).kind(PipelineObjectKind.TABLE).objectName("sales")
                .build());
        when(store.read(7L)).thenReturn(request(stream(true, SchemaChangePolicy.WIDEN, null, null)).definition());

        assertThatThrownBy(() -> service.validate(request(stream(false, SchemaChangePolicy.WIDEN, null, null)), 7L))
                .isInstanceOf(BusinessException.class).hasMessageContaining("sales").hasMessageContaining("놓아주");
        assertThat(service.validate(request(stream(true, SchemaChangePolicy.WIDEN, null, null)), 7L)).isNotNull();
    }

    private static Stream stream(boolean adopt, SchemaChangePolicy policy, List<Child> children, List<String> keys) {
        return new Stream("sales", SyncMode.FULL_REFRESH_OVERWRITE, null, null, COLUMNS, keys, null, null, null, policy,
                null, null, null, children, null, adopt ? Boolean.TRUE : null);
    }

    private static PipelineSaveRequest request(Stream s) {
        HttpSource http = new HttpSource("GET", "https://api.example.com/sales", null, null, null, null, null, null,
                "items", null, null);
        return new PipelineSaveRequest("sales", PipelineSourceKind.HTTP, TARGET, null, null, false,
                new PipelineDefinition(http, null, List.of(s)), null, null, null, null, null);
    }
}
