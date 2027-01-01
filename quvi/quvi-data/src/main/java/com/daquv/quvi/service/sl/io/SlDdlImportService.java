package com.daquv.quvi.service.sl.io;

import com.daquv.quvi.service.sl.DescriptionTextLimits;
import com.daquv.quvi.service.sl.SemanticTablePhysicalTables;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.dto.sl.SlDdlImportPreviewDto;
import com.daquv.quvi.dto.sl.SlDdlImportRequest;
import com.daquv.quvi.dto.sl.SlImportResultDto;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.event.SemanticCacheEvents;
import com.daquv.quvi.service.introspection.TypeMapper;
import com.daquv.quvi.util.Utf8Text;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * DDL 로 Semantic Table 을 만든다 — import-from-db 가 DB 에 닿지 못할 때(구축 초기의 연결 문제 등) 받은 테이블 명세로
 * Semantic Layer 를 먼저 세우는 길. 만든 Semantic Table 은 Unverified 이고, import-from-db 가 그 Physical Table 을 보면
 * 풀린다({@link SemanticTable#isUnverified}).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SlDdlImportService {

    static final String NEW = "NEW";
    static final String EXISTS = "EXISTS";

    private final SlImportService importService;
    private final SemanticTablePhysicalTables physicalTables;
    private final SemanticTableRepository tableRepository;
    private final VersionWriteGuard versionWriteGuard;
    private final ApplicationEventPublisher eventPublisher;

    @Transactional(readOnly = true)
    public SlDdlImportPreviewDto preview(Long versionId, SlDdlImportRequest request) {
        Long sourceId = importService.resolveSourceCoordinate(versionId, request.getConnectionId());
        CreateTableDdl.Result parsed = parse(sourceId, request);
        List<CreateTableDdl.Table> fresh = parsed.tables().stream()
                .filter(t -> !existing(versionId, sourceId, t, request))
                .toList();
        Set<CreateTableDdl.Table> freshSet = new HashSet<>(fresh);
        List<SlDdlImportPreviewDto.TablePreview> tables = parsed.tables().stream()
                .map(t -> SlDdlImportPreviewDto.TablePreview.builder()
                        .tableName(t.name())
                        .schema(schemaOf(t, request))
                        .database(databaseOf(t, request))
                        .status(freshSet.contains(t) ? NEW : EXISTS)
                        .hasComment(t.comment() != null)
                        .columns(t.columns().stream()
                                .map(c -> SlDdlImportPreviewDto.ColumnPreview.builder()
                                        .columnName(c.name())
                                        .declaredType(c.type())
                                        .mappedType(TypeMapper.mapDbTypeToDataType(c.type()))
                                        .build())
                                .toList())
                        .build())
                .toList();
        List<SlDdlImportPreviewDto.Refusal> refusals = new ArrayList<>(refusalsOf(parsed));
        refusals.addAll(nameRefusalsOf(versionId, fresh));
        refusals.sort(Comparator.comparingInt(SlDdlImportPreviewDto.Refusal::getStatement));
        return SlDdlImportPreviewDto.builder()
                .tables(tables)
                .refusals(refusals)
                .ignoredStatements(parsed.ignoredStatements())
                .build();
    }

    @Transactional
    public SlImportResultDto importDdl(Long versionId, SlDdlImportRequest request) {
        versionWriteGuard.rejectIfNotWritable(versionId);
        Long sourceId = importService.resolveSourceCoordinate(versionId, request.getConnectionId());
        CreateTableDdl.Result parsed = parse(sourceId, request);
        // 일부만 들이면 운영자가 붙여 넣은 명세와 Semantic Layer 가 어디서 갈렸는지 아무도 모른다 — 통째로 거부한다.
        if (!parsed.refusals().isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, String.join(" / ",
                    parsed.refusals().stream().map(r -> "문장 " + r.statement() + ": " + r.reason()).toList()));
        }
        if (parsed.tables().isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "CREATE TABLE 문장이 없다");
        }

        int tablesCreated = 0;
        int tablesSkipped = 0;
        int columnsCreated = 0;
        for (CreateTableDdl.Table table : parsed.tables()) {
            // 이미 있는 Semantic Table 은 DB 에서 왔든 DDL 에서 왔든 건드리지 않는다 — physical 축을 다시 쓰는 길은
            // import-from-db 하나다.
            if (existing(versionId, sourceId, table, request)) {
                tablesSkipped++;
                continue;
            }
            importService.rejectIfNewTableNameTaken(versionId, table.name());
            // 부모를 자식 INSERT 전에 내보낸다 — 이유는 SlImportService 의 새 테이블 경로와 같다.
            SemanticTable created = SemanticTable.builder()
                    .versionId(versionId)
                    .universeSourceId(sourceId)
                    .tableName(table.name())
                    .schemaName(schemaOf(table, request))
                    .dbName(databaseOf(table, request))
                    .description(truncate(table.comment()))
                    .build();
            created.markUnverified();
            SemanticTable saved = tableRepository.saveAndFlush(created);
            tablesCreated++;
            for (CreateTableDdl.Column column : table.columns()) {
                importService.createColumn(saved, column.name(), TypeMapper.mapDbTypeToDataType(column.type()),
                        column.comment());
                columnsCreated++;
            }
            log.info("DDL → Unverified semantic table '{}' with {} semantic columns", saved.getName(),
                    table.columns().size());
        }
        eventPublisher.publishEvent(new SemanticCacheEvents.VersionChanged(versionId));
        return SlImportResultDto.builder()
                .tablesCreated(tablesCreated)
                .tablesSkipped(tablesSkipped)
                .columnsCreated(columnsCreated)
                .build();
    }

    // 두 번 정의는 적힌 한정이 아니라 놓일 자리로 가른다 — 요청이나 소스의 기본 schema 가 public 이면 orders 와
    // public.orders 는 같은 Physical Table 이다. 적힌 대로 가르면 둘째는 첫째가 만든 semantic table 에 걸려 EXISTS 로
    // 거절 없이 버려진다.
    private CreateTableDdl.Result parse(Long sourceId, SlDdlImportRequest request) {
        CreateTableDdl.Result parsed = CreateTableDdl.parse(request.getDdl());
        SemanticTablePhysicalTables.Defaults defaults = physicalTables.defaults();
        Set<SemanticTablePhysicalTables.Coordinate> places = new HashSet<>();
        List<CreateTableDdl.Table> tables = new ArrayList<>();
        List<CreateTableDdl.Refusal> refusals = new ArrayList<>(parsed.refusals());
        for (CreateTableDdl.Table table : parsed.tables()) {
            if (places.add(defaults.of(sourceId, databaseOf(table, request), schemaOf(table, request), table.name()))) {
                tables.add(table);
            } else {
                refusals.add(new CreateTableDdl.Refusal(table.statement(),
                        "테이블 '" + table.name() + "' 을 두 번 정의했다"));
            }
        }
        refusals.sort(Comparator.comparingInt(CreateTableDdl.Refusal::statement));
        return new CreateTableDdl.Result(tables, refusals, parsed.ignoredStatements());
    }

    private boolean existing(Long versionId, Long sourceId, CreateTableDdl.Table table, SlDdlImportRequest request) {
        return physicalTables.find(versionId, sourceId, databaseOf(table, request), schemaOf(table, request),
                table.name()).isPresent();
    }

    private static String schemaOf(CreateTableDdl.Table table, SlDdlImportRequest request) {
        return table.schema() != null ? table.schema() : blankToNull(request.getSchema());
    }

    private static String databaseOf(CreateTableDdl.Table table, SlDdlImportRequest request) {
        return table.database() != null ? table.database() : blankToNull(request.getDatabase());
    }

    private static List<SlDdlImportPreviewDto.Refusal> refusalsOf(CreateTableDdl.Result parsed) {
        return parsed.refusals().stream()
                .map(r -> new SlDdlImportPreviewDto.Refusal(r.statement(), r.reason()))
                .toList();
    }

    // 실행이 새 테이블마다 부르는 이름 검사를 그대로 돌린다 — 미리보기가 따로 판정하면 실행과 어긋난다. 실행에선 앞서 만든
    // Semantic Table 이 뒤의 것의 이름을 막으므로, 이 DDL 안의 겹침도 여기서 거절로 센다.
    private List<SlDdlImportPreviewDto.Refusal> nameRefusalsOf(Long versionId, List<CreateTableDdl.Table> fresh) {
        List<SlDdlImportPreviewDto.Refusal> refusals = new ArrayList<>();
        Set<String> earlier = new HashSet<>();
        for (CreateTableDdl.Table table : fresh) {
            if (!earlier.add(table.name().toLowerCase(Locale.ROOT))) {
                refusals.add(new SlDdlImportPreviewDto.Refusal(table.statement(),
                        "테이블 '" + table.name() + "' 의 이름을 이 DDL 의 앞선 테이블이 이미 쓴다"
                                + " — 한쪽은 빼고 가져온 뒤 다른 이름을 붙일 것"));
                continue;
            }
            try {
                importService.rejectIfNewTableNameTaken(versionId, table.name());
            } catch (BusinessException e) {
                refusals.add(new SlDdlImportPreviewDto.Refusal(table.statement(), e.getMessage()));
            }
        }
        return refusals;
    }

    private static String truncate(String comment) {
        if (comment == null || comment.isBlank()) return null;
        return Utf8Text.truncateToBytes(comment.strip(), DescriptionTextLimits.MAX_BYTES);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
