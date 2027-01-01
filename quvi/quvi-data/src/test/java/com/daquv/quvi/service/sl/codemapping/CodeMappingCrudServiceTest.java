package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.dto.codemapping.CodeMappingDto;
import com.daquv.quvi.dto.codemapping.CodeValueDto;
import com.daquv.quvi.entity.CodeCollection;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.CodeValue;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.service.event.SemanticCacheEvents;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 수기 쓰기의 계약: (1) 쓰기는 그 mapping 행의 version 으로 쓰기 게이트를 지나고(active main 이면
 * 아무것도 쓰지 않는다), (2) 수기 쓰기는 수집 값을 지우지 않는다 — 같은 이름이면 읽을 때 가린다, (3) 기존 수기 값과의
 * 충돌 규칙은 등록·수정이 같다, (4) 캐시 무효화 단위는 그 version, (5) 선택 삭제의 소유 계약과 IN 청크, (6) 수집 쿼리의
 * Operator 는 그 문장을 쓴 사람이다 — 요청이 남의 계정을 적어도, 다른 사람이 쓴 문장이 이전 작성자의 권한을 물려받지도 않는다,
 * (7) 자동 수집은 active main 의 시점만 돌므로 다음 수집 시각은 active main 의 행에만 온다 — 한 번도 수집하지 않은 행은 cron 이
 * 맞는 다음 시각도 따로 온다.
 *
 * Rule: CM-C7, CM-C8, CM-C9, CM-C10, CM-C11, CM-I5, CM-I12, CM-I14
 */
@ExtendWith(MockitoExtension.class)
class CodeMappingCrudServiceTest {

    private static final Long MAPPING_ID = 7L;
    private static final Long UNIVERSE_ID = 42L;
    private static final Long BRANCH_ID = 500L;

    @Mock private CodeMappingRepository codeMappingRepository;
    @Mock private CodeValueRepository codeValueRepository;
    @Mock private CodeAutoValueStore codeAutoValueStore;
    @Mock private LayerVersionRepository layerVersionRepository;
    @Mock private VersionWriteGuard versionWriteGuard;
    @Mock private SettingService settingService;
    @Mock private UniverseService universeService;
    @Mock private DbSourceService dbConnectionService;
    @Mock private SlVersionService slVersionService;
    @Mock private ApplicationEventPublisher eventPublisher;

    @InjectMocks
    private CodeMappingCrudService service;

    @BeforeEach
    void setUp() {
        CodeMapping mapping = CodeMapping.builder()
                .id(MAPPING_ID)
                .columnHint("bank_cd")
                .universeId(UNIVERSE_ID)
                .versionId(BRANCH_ID)
                .build();
        lenient().when(codeMappingRepository.findById(MAPPING_ID)).thenReturn(Optional.of(mapping));
        lenient().when(codeMappingRepository.findByVersionIdAndColumnHint(anyLong(), any()))
                .thenReturn(Optional.empty());
        lenient().when(codeValueRepository.saveAll(any()))
                .thenAnswer(inv -> List.copyOf(inv.<List<CodeValue>>getArgument(0)));
    }

    private static CodeValue existing(Long id, String name, String codeValue) {
        return CodeValue.builder().id(id).codeMappingId(MAPPING_ID)
                .name(name).codeValue(codeValue).source("manual").build();
    }

    private static CodeValueDto dto(String name, String codeValue) {
        return CodeValueDto.builder().name(name).codeValue(codeValue).build();
    }

    private void existingRows(CodeValue... rows) {
        when(codeValueRepository.findByCodeMappingIdAndNameIn(eq(MAPPING_ID), anyCollection()))
                .thenAnswer(inv -> {
                    Collection<?> names = inv.getArgument(1);
                    return List.of(rows).stream().filter(r -> names.contains(r.getName())).toList();
                });
    }

    private void branchIsMain() {
        doThrow(new BusinessException(ExceptionMessage.MAIN_VERSION_NOT_WRITABLE))
                .when(versionWriteGuard).rejectIfNotWritable(BRANCH_ID);
    }

    // ==================== version 쓰기 게이트 ====================

    @Test
    @DisplayName("invariant — mapping 의 version 이 쓸 수 없는 version 이면 값 등록은 아무것도 쓰지 않는다")
    void valueWriteOnUnwritableVersionWritesNothing() {
        branchIsMain();

        assertThatThrownBy(() -> service.bulkCreateValues(MAPPING_ID, List.of(dto("토스뱅크", "0092"))))
                .isInstanceOf(BusinessException.class);

        verify(codeValueRepository, never()).saveAll(any());
        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    @DisplayName("invariant — mapping 수정·삭제도 그 행의 version 으로 게이트를 지난다")
    void mappingEditsGoThroughTheGateOfTheRowsVersion() {
        branchIsMain();

        assertThatThrownBy(() -> service.updateMapping("op", MAPPING_ID,
                CodeMappingDto.builder().description("x").build())).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.deleteMapping(MAPPING_ID)).isInstanceOf(BusinessException.class);

        verify(codeMappingRepository, never()).save(any());
        verify(codeMappingRepository, never()).delete(any());
    }

    @Test
    @DisplayName("invariant — mapping 생성은 요청 version 으로 게이트를 지나고, 막히면 행을 만들지 않는다")
    void createOnUnwritableVersionCreatesNothing() {
        doThrow(new BusinessException(ExceptionMessage.MAIN_VERSION_NOT_WRITABLE))
                .when(versionWriteGuard).rejectIfNotWritable(10L);

        assertThatThrownBy(() -> service.createMapping("op",
                CodeMappingDto.builder().columnHint("bank_cd").build(), 10L))
                .isInstanceOf(BusinessException.class);

        verify(codeMappingRepository, never()).save(any());
    }

    @Test
    @DisplayName("boundary — 4000바이트를 넘는 설명·수집 쿼리는 DB 오류가 아니라 길이 안내로 거절되고 아무것도 쓰지 않는다")
    void overlongTextsAreRefusedBeforeTheDb() {
        String koreanOver = "가".repeat(1334);
        when(layerVersionRepository.findById(BRANCH_ID)).thenReturn(Optional.of(
                LayerVersion.builder().universeId(UNIVERSE_ID).build()));

        assertThatThrownBy(() -> service.updateMapping("op", MAPPING_ID,
                CodeMappingDto.builder().description(koreanOver).build()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("UTF-8 4000바이트");
        assertThatThrownBy(() -> service.updateMapping("op", MAPPING_ID,
                CodeMappingDto.builder().collectionQuery("SELECT '" + koreanOver + "' FROM t").build()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("수집 쿼리");
        assertThatThrownBy(() -> service.createMapping("op",
                CodeMappingDto.builder().columnHint("bank_cd").description(koreanOver).build(), BRANCH_ID))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Code Mapping 설명");

        verify(codeMappingRepository, never()).save(any());
    }

    @Test
    @DisplayName("invariant — mapping 은 다른 Universe 로 옮길 수 없다")
    void updateRejectsUniverseMove() {
        assertThatThrownBy(() -> service.updateMapping("op", MAPPING_ID,
                CodeMappingDto.builder().universeId(88L).build()))
                .isInstanceOf(BusinessException.class);

        verify(codeMappingRepository, never()).save(any());
    }

    // ==================== 수기 쓰기는 수집 값을 지우지 않는다 ====================

    @Test
    @DisplayName("invariant — 수기 등록은 같은 이름의 수집 값이 있어도 수기 행만 더한다 (가리는 것은 읽을 때)")
    void manualCreateNeverDeletesAnything() {
        existingRows();

        service.bulkCreateValues(MAPPING_ID, List.of(dto("카카오뱅크", "004528")));

        verify(codeValueRepository, never()).deleteAll(any());
        verify(codeValueRepository).saveAll(any());
    }

    // ==================== manual over manual — 거부 ====================

    @Test
    @DisplayName("invariant — 같은 코드명의 기존 수기 값은 기본 거부 (값 변경은 수정·삭제 경로로)")
    void manualCreateRejectsExistingManualWithDifferentCodeValue() {
        existingRows(existing(2L, "카카오뱅크", "090"));

        assertThatThrownBy(() -> service.bulkCreateValues(MAPPING_ID, List.of(dto("카카오뱅크", "004528"))))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("이미 코드값");

        verify(codeValueRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("invariant — 완전 동일 행(이름+코드값)은 allowDuplicateName 이어도 거부")
    void manualCreateRejectsExactDuplicateEvenWhenDuplicateNamesAllowed() {
        existingRows(existing(2L, "카카오뱅크", "004528"));

        assertThatThrownBy(() -> service.bulkCreateValues(
                MAPPING_ID, List.of(dto("카카오뱅크", "004528")), true))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("이미 등록되어 있습니다");
    }

    @Test
    @DisplayName("invariant — allowDuplicateName 이면 같은 이름의 수기 다중 행 허용 (기존 행 보존)")
    void manualCreateAllowsMultipleManualRowsWhenOptedIn() {
        existingRows(existing(2L, "카카오뱅크", "090"));

        List<CodeValueDto> created = service.bulkCreateValues(
                MAPPING_ID, List.of(dto("카카오뱅크", "004528")), true);

        assertThat(created).hasSize(1);
        verify(codeValueRepository, never()).deleteAll(any());
    }

    // ==================== 캐시 무효화 단위 ====================

    @Test
    @DisplayName("invariant — 수기 값 변경은 그 version 하나만 비운다")
    void valueChangePublishesVersionChanged() {
        existingRows();

        service.bulkCreateValues(MAPPING_ID, List.of(dto("토스뱅크", "0092")));

        ArgumentCaptor<SemanticCacheEvents.VersionChanged> event =
                ArgumentCaptor.forClass(SemanticCacheEvents.VersionChanged.class);
        verify(eventPublisher).publishEvent(event.capture());
        assertThat(event.getValue().versionId()).isEqualTo(BRANCH_ID);
    }

    @Test
    @DisplayName("invariant — mapping 생성도 그 version 을 비운다 (값 0건이어도)")
    void mappingCreatePublishesVersionChanged() {
        when(layerVersionRepository.findById(BRANCH_ID)).thenReturn(Optional.of(
                LayerVersion.builder().universeId(UNIVERSE_ID).build()));
        when(codeMappingRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        CodeMappingDto created = service.createMapping("operator",
                CodeMappingDto.builder().columnHint("bank_cd").build(), BRANCH_ID);

        assertThat(created.getVersionId()).isEqualTo(BRANCH_ID);
        assertThat(created.getUniverseId()).isEqualTo(UNIVERSE_ID);
        verify(eventPublisher).publishEvent(new SemanticCacheEvents.VersionChanged(BRANCH_ID));
    }

    // ==================== 다음 수집 시각은 active main 의 행에만 ====================

    @Test
    @DisplayName("invariant — Branch 의 매핑은 자동 수집이 돌지 않으므로 다음 수집 시각을 주지 않고, active main 의 매핑은 준다")
    void nextCollectionIsPromisedOnlyOnActiveMain() {
        Long mainId = 400L;
        LayerVersion main = LayerVersion.builder().universeId(UNIVERSE_ID).branchName("main").build();
        ReflectionTestUtils.setField(main, "versionId", mainId);
        when(slVersionService.findMainVersionForUniverse(UNIVERSE_ID)).thenReturn(Optional.of(main));
        for (Long versionId : List.of(BRANCH_ID, mainId)) {
            when(codeMappingRepository.findByVersionIdOrderByColumnHint(versionId)).thenReturn(List.of(
                    CodeMapping.builder().id(MAPPING_ID).columnHint("bank_cd").universeId(UNIVERSE_ID)
                            .versionId(versionId).collectionQuery("SELECT name, code FROM bank")
                            .collectionOperatorUserId("author").schedule("0 0 3 * * *").build()));
        }

        assertThat(service.getMappings("op", BRANCH_ID)).singleElement()
                .satisfies(m -> assertThat(m.getNextCollectionAt()).isNull())
                .satisfies(m -> assertThat(m.getNextScheduledAt()).isNull());
        // 한 번도 수집하지 않은 main 매핑은 다음 tick 에 돈다 — 지금이 다음 회차다.
        assertThat(service.getMappings("op", mainId)).singleElement()
                .satisfies(m -> assertThat(m.getNextCollectionAt()).isNotNull());
    }

    @Test
    @DisplayName("invariant — 한 번도 수집하지 않은 main 매핑은 다음 회차(지금)와 함께 cron 이 맞는 다음 시각을 따로 준다 — 수집한 뒤에는 주지 않는다")
    void neverCollectedMappingCarriesTheCronsNextTime() {
        Long mainId = 400L;
        LayerVersion main = LayerVersion.builder().universeId(UNIVERSE_ID).branchName("main").build();
        ReflectionTestUtils.setField(main, "versionId", mainId);
        when(slVersionService.findMainVersionForUniverse(UNIVERSE_ID)).thenReturn(Optional.of(main));
        when(codeMappingRepository.findByVersionIdOrderByColumnHint(mainId)).thenReturn(List.of(
                CodeMapping.builder().id(MAPPING_ID).columnHint("bank_cd").universeId(UNIVERSE_ID)
                        .versionId(mainId).collectionQuery("SELECT name, code FROM bank")
                        .collectionOperatorUserId("author").schedule("0 0 3 31 * *").build()));

        LocalDateTime before = LocalDateTime.now();
        CodeMappingDto never = service.getMappings("op", mainId).get(0);
        assertThat(never.getNextScheduledAt())
                .isAfter(before)
                .satisfies(t -> assertThat(t.getDayOfMonth()).isEqualTo(31))
                .satisfies(t -> assertThat(t.toLocalTime()).isEqualTo(LocalTime.of(3, 0)));

        CodeCollection collected = CodeCollection.builder().lastCollectedAt(before.minusHours(1)).build();
        when(codeAutoValueStore.collectionsOf(any())).thenReturn(Map.of(MAPPING_ID, collected));
        CodeMappingDto after = service.getMappings("op", mainId).get(0);
        assertThat(after.getNextCollectionAt()).isNotNull();
        assertThat(after.getNextScheduledAt()).isNull();
    }

    // ==================== Operator 는 수집 쿼리를 쓴 사람 ====================

    private void collectingMapping(String query, String operator) {
        when(codeMappingRepository.findById(MAPPING_ID)).thenReturn(Optional.of(CodeMapping.builder()
                .id(MAPPING_ID).columnHint("bank_cd").universeId(UNIVERSE_ID).versionId(BRANCH_ID)
                .collectionQuery(query).collectionOperatorUserId(operator).build()));
        lenient().when(codeMappingRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    @DisplayName("invariant — 등록에서 남의 계정을 Operator 로 적으면 거부하고, 비우면 등록하는 사람이 맡는다")
    void createTakesTheWriterAsOperator_andRefusesAnotherAccount() {
        when(layerVersionRepository.findById(BRANCH_ID)).thenReturn(Optional.of(
                LayerVersion.builder().universeId(UNIVERSE_ID).build()));

        assertThatThrownBy(() -> service.createMapping("editor", CodeMappingDto.builder().columnHint("bank_cd")
                .collectionQuery("SELECT name, code FROM bank").collectionOperatorUserId("sysadmin").build(), BRANCH_ID))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("sysadmin");
        verify(codeMappingRepository, never()).save(any());

        when(codeMappingRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        CodeMappingDto created = service.createMapping("editor", CodeMappingDto.builder().columnHint("bank_cd")
                .collectionQuery("SELECT name, code FROM bank").build(), BRANCH_ID);
        assertThat(created.getCollectionOperatorUserId()).isEqualTo("editor");
    }

    @Test
    @DisplayName("invariant — 다른 사람이 수집 쿼리를 고치면 이전 Operator 가 아니라 고친 사람의 권한으로 돈다")
    void rewritingTheQueryMakesTheWriterTheOperator() {
        collectingMapping("SELECT name, code FROM bank", "author");

        CodeMappingDto updated = service.updateMapping("editor", MAPPING_ID, CodeMappingDto.builder()
                .collectionQuery("SELECT name, code FROM secret").collectionOperatorUserId("author").build());

        assertThat(updated.getCollectionOperatorUserId()).isEqualTo("editor");
    }

    @Test
    @DisplayName("invariant — 수정에서 지금 Operator 도 자신도 아닌 계정을 적으면 아무것도 쓰지 않는다")
    void updateRefusesNamingAnotherAccount() {
        collectingMapping("SELECT name, code FROM bank", "author");

        assertThatThrownBy(() -> service.updateMapping("editor", MAPPING_ID,
                CodeMappingDto.builder().collectionOperatorUserId("sysadmin").build()))
                .isInstanceOf(BusinessException.class);

        verify(codeMappingRepository, never()).save(any());
    }

    @Test
    @DisplayName("invariant — 수집 쿼리를 그대로 두는 수정은 Operator 를 남기고, 자기 계정을 적거나 비우면 그 사람이 맡는다")
    void unchangedQueryKeepsTheOperator_unlessTheWriterTakesIt() {
        collectingMapping("SELECT name, code FROM bank", "author");

        assertThat(service.updateMapping("editor", MAPPING_ID, CodeMappingDto.builder()
                .collectionQuery("  SELECT name, code FROM bank  ").description("은행 코드")
                .collectionOperatorUserId("author").build()).getCollectionOperatorUserId()).isEqualTo("author");
        assertThat(service.updateMapping("editor", MAPPING_ID, CodeMappingDto.builder()
                .collectionOperatorUserId("").build()).getCollectionOperatorUserId()).isEqualTo("editor");
    }

    @Test
    @DisplayName("invariant — 쓰는 사람이 없는 호출은 수집 쿼리를 등록하지도 바꾸지도 못한다 — Operator 없는 수집 쿼리는 저장되지 않는다")
    void writingAQueryWithNoWriterIsRefused() {
        when(layerVersionRepository.findById(BRANCH_ID)).thenReturn(Optional.of(
                LayerVersion.builder().universeId(UNIVERSE_ID).build()));

        assertThatThrownBy(() -> service.createMapping(null, CodeMappingDto.builder().columnHint("bank_cd")
                .collectionQuery("SELECT name, code FROM bank").build(), BRANCH_ID))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Operator");

        collectingMapping("SELECT name, code FROM bank", "author");
        assertThatThrownBy(() -> service.updateMapping(null, MAPPING_ID, CodeMappingDto.builder()
                .collectionQuery("SELECT name, code FROM secret").collectionOperatorUserId("author").build()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Operator");
        verify(codeMappingRepository, never()).save(any());

        assertThatCode(() -> service.updateMapping(null, MAPPING_ID, CodeMappingDto.builder().collectionQuery("").build()))
                .as("수집 쿼리를 비우는 것은 Operator 가 필요 없다").doesNotThrowAnyException();
    }

    // ==================== 단건 경로 합류 ====================

    @Test
    @DisplayName("invariant — createValue 도 같은 검증·충돌 규칙을 통과한다 (진입점별 규칙 분기 금지)")
    void createValueGoesThroughTheSameContract() {
        existingRows(existing(2L, "카카오뱅크", "090"));

        assertThatThrownBy(() -> service.createValue(MAPPING_ID, dto("카카오뱅크", "004528")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("이미 코드값");
    }

    @Test
    @DisplayName("invariant — createValue 는 정규화된 값을 수기 값으로 저장한다")
    void createValueStoresNormalizedManualValue() {
        existingRows();

        service.createValue(MAPPING_ID, CodeValueDto.builder().name("  토스뱅크  ").codeValue("0092")
                .source("auto").build());

        ArgumentCaptor<List<CodeValue>> saved = ArgumentCaptor.forClass(List.class);
        verify(codeValueRepository).saveAll(saved.capture());
        assertThat(saved.getValue()).singleElement().satisfies(v -> {
            assertThat(v.getName()).isEqualTo("토스뱅크");
            assertThat(v.getSource()).isEqualTo("manual");
        });
    }

    // ==================== 개별 수정 — 등록과 같은 계약 ====================

    @Test
    @DisplayName("invariant — 수정도 같은 입력 계약을 통과한다 (수정만 뚫린 뒷문 금지)")
    void updateValueGoesThroughTheSameContract() {
        CodeValue target = existing(5L, "카카오뱅크", "004528");
        when(codeValueRepository.findById(5L)).thenReturn(Optional.of(target));

        assertThatThrownBy(() -> service.updateValue(5L, dto("카카오뱅크", "카카오\t뱅크")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("제어문자");

        verify(codeValueRepository, never()).save(any(CodeValue.class));
    }

    @Test
    @DisplayName("invariant — 코드값만 바꾸는 수정은 자기 자신과 충돌하지 않는다")
    void updateValueDoesNotConflictWithItself() {
        CodeValue target = existing(5L, "카카오뱅크", "090");
        when(codeValueRepository.findById(5L)).thenReturn(Optional.of(target));
        when(codeValueRepository.save(any(CodeValue.class))).thenAnswer(inv -> inv.getArgument(0));
        existingRows(target);

        CodeValueDto result = service.updateValue(5L, dto("카카오뱅크", "004528"));

        assertThat(result.getCodeValue()).isEqualTo("004528");
    }

    @Test
    @DisplayName("invariant — 다른 행의 코드명으로 바꾸면 등록과 같은 이유로 거부")
    void updateValueRejectsCollisionWithAnotherManualRow() {
        CodeValue target = existing(5L, "토스뱅크", "0092");
        CodeValue other = existing(6L, "카카오뱅크", "090");
        when(codeValueRepository.findById(5L)).thenReturn(Optional.of(target));
        existingRows(target, other);

        assertThatThrownBy(() -> service.updateValue(5L, dto("카카오뱅크", "004528")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("이미 코드값");

        verify(codeValueRepository, never()).save(any(CodeValue.class));
    }

    @Test
    @DisplayName("invariant — 수정은 정규화된 값을 저장한다")
    void updateValueStoresNormalizedValue() {
        CodeValue target = existing(5L, "토스뱅크", "0092");
        when(codeValueRepository.findById(5L)).thenReturn(Optional.of(target));
        when(codeValueRepository.save(any(CodeValue.class))).thenAnswer(inv -> inv.getArgument(0));
        existingRows(target);

        CodeValueDto result = service.updateValue(5L, dto("  토스뱅크  ", (char) 0x200B + "0092X"));

        assertThat(result.getName()).isEqualTo("토스뱅크");
        assertThat(result.getCodeValue()).isEqualTo("0092X");
    }

    // ==================== 선택 삭제 — 소유 계약 ====================

    @Test
    @DisplayName("invariant — 요청 id 중 하나라도 이 매핑의 수기 값이 아니면 아무것도 지우지 않는다")
    void bulkDeleteRejectsIdsNotBelongingToMapping() {
        when(codeValueRepository.findByCodeMappingIdAndIdIn(eq(MAPPING_ID), anyCollection()))
                .thenReturn(List.of(existing(1L, "카카오뱅크", "090")));

        assertThatThrownBy(() -> service.bulkDeleteValues(MAPPING_ID, List.of(1L, 999L)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("아무것도 삭제되지 않았습니다");

        verify(codeValueRepository, never()).deleteAll(any());
    }

    @Test
    @DisplayName("property — 삭제 대상 조회는 매핑 한정 + 청크 (Oracle IN 1000개 제한)")
    void bulkDeleteLooksUpScopedAndChunked() {
        List<Long> ids = new ArrayList<>();
        List<CodeValue> rows = new ArrayList<>();
        for (long i = 1; i <= 1200; i++) {
            ids.add(i);
            rows.add(existing(i, "name" + i, "code" + i));
        }
        when(codeValueRepository.findByCodeMappingIdAndIdIn(eq(MAPPING_ID), anyCollection()))
                .thenAnswer(inv -> {
                    Collection<?> chunk = inv.getArgument(1);
                    assertThat(chunk.size())
                            .as("IN 리스트는 500개 이하로 잘려야 한다")
                            .isLessThanOrEqualTo(500);
                    return rows.stream().filter(r -> chunk.contains(r.getId())).toList();
                });

        service.bulkDeleteValues(MAPPING_ID, ids);

        verify(codeValueRepository, times(3))
                .findByCodeMappingIdAndIdIn(eq(MAPPING_ID), anyCollection());
        verify(codeValueRepository).deleteAll(any());
    }

    @Test
    @DisplayName("property — 충돌 판정은 요청에 등장한 코드명만 조회한다 (대형 매핑 전체를 읽지 않는다)")
    void conflictLookupIsScopedToRequestedNames() {
        existingRows();

        service.bulkCreateValues(MAPPING_ID, List.of(dto("토스뱅크", "0092")));

        ArgumentCaptor<Collection<String>> names = ArgumentCaptor.forClass(Collection.class);
        verify(codeValueRepository).findByCodeMappingIdAndNameIn(eq(MAPPING_ID), names.capture());
        assertThat(names.getValue()).containsExactly("토스뱅크");
        verify(codeValueRepository, never()).findByCodeMappingIdOrderByName(anyLong());
    }
}
