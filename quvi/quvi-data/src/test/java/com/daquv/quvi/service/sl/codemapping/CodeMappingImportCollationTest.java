package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — {@code deleteMissing} 가져오기는 같은 가져오기가 찾아 덮어쓴 mapping 을 "JSON 에 없다"며
 * 지우지 않는다. DB 의 문자열 비교가 대소문자·뒤 공백을 무시해도(MySQL·MSSQL 기본 collation) 그렇다.
 *
 * <p>H2 는 정확 비교라 이 갈림을 재현하지 못한다 — repository 를 그런 collation 처럼 답하게 세운다.
 *
 * Rule: CM-J7
 */
@ExtendWith(MockitoExtension.class)
class CodeMappingImportCollationTest {

    private static final Long BRANCH_ID = 500L;

    @Mock private CodeMappingRepository codeMappingRepository;
    @Mock private CodeValueRepository codeValueRepository;
    @Mock private CodeMappingCrudService codeMappingCrudService;
    @Mock private CodeAutoValueStore codeAutoValueStore;
    @Mock private LayerVersionRepository layerVersionRepository;
    @Mock private VersionWriteGuard versionWriteGuard;
    @Mock private ApplicationEventPublisher eventPublisher;

    @InjectMocks private CodeMappingPortabilityService portabilityService;

    private final List<CodeMapping> stored = new ArrayList<>();

    @BeforeEach
    void setUp() {
        when(layerVersionRepository.findById(BRANCH_ID))
                .thenReturn(Optional.of(LayerVersion.builder().universeId(42L).build()));
        // 대소문자 무시 + 뒤 공백 무시 비교 — MySQL·MSSQL 기본 collation 의 '='.
        when(codeMappingRepository.findByVersionIdAndColumnHint(eq(BRANCH_ID), anyString()))
                .thenAnswer(inv -> stored.stream()
                        .filter(m -> collationKey(m.getColumnHint()).equals(collationKey(inv.getArgument(1))))
                        .findFirst());
        when(codeMappingRepository.findByVersionIdOrderByColumnHint(BRANCH_ID))
                .thenAnswer(inv -> List.copyOf(stored));
        when(codeMappingRepository.save(any(CodeMapping.class))).thenAnswer(inv -> inv.getArgument(0));
        doAnswer(inv -> stored.removeIf(m -> m.getId().equals(inv.getArgument(0))))
                .when(codeMappingCrudService).deleteMapping(anyLong());
    }

    @Test
    @DisplayName("invariant — 대소문자·뒤 공백만 다른 hint 로 덮어쓴 mapping 은 같은 가져오기에서 지워지지 않는다")
    void overwrittenByCollationMatch_isNotDeletedAsMissing() {
        stored.add(mapping(1L, "BR_CD"));
        stored.add(mapping(2L, "BANK_CD "));
        stored.add(mapping(3L, "CARD_CD"));

        Map<String, Object> summary = portabilityService.importJson(BRANCH_ID,
                Map.of("codeMappings", List.of(row("br_cd"), row("BANK_CD"))), true, "importer");

        assertThat(summary).containsEntry("added", 0).containsEntry("updated", 2).containsEntry("deleted", 1);
        assertThat(stored).extracting(CodeMapping::getId).containsExactly(1L, 2L);
    }

    private static String collationKey(String hint) {
        return hint.stripTrailing().toLowerCase();
    }

    private static CodeMapping mapping(Long id, String columnHint) {
        return CodeMapping.builder().id(id).columnHint(columnHint).universeId(42L).versionId(BRANCH_ID).build();
    }

    private static Map<String, Object> row(String columnHint) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("columnHint", columnHint);
        return row;
    }
}
