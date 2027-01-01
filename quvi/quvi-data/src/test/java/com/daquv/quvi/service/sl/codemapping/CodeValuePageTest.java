package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.dto.codemapping.CodeValueDto;
import com.daquv.quvi.dto.codemapping.CodeValuePageDto;
import com.daquv.quvi.entity.CodeAutoValue;
import com.daquv.quvi.entity.CodeCollection;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.CodeValue;
import com.daquv.quvi.repository.CodeAutoValueRepository;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.service.sl.BaseSlIntegrationTest;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

/**
 * Purpose: incident — 2026-10-20 수집 값이 수십만인 mapping 을 수집하자 상세 화면이 값 전부를 한 번에 받아 그리다 멈췄다.
 *
 * <p>잠그는 주장: 값 화면은 요청한 크기만큼만 받는다 — 직접 입력 값이 앞에, 수집 값이 뒤에 서고, 페이지가 둘의 경계에
 * 걸쳐도 빠지거나 겹치는 행이 없다. 거르기는 이름·코드 글자와 출처로 서버가 하고, 가려진 수집 값은 가린 코드를 싣는다.
 * 목록이 싣는 값 수는 값을 읽지 않고 세되, 지금 쓰는 값(가려진 수집 값 제외)과 같은 수다.
 *
 * Rule: CM-A11
 */
class CodeValuePageTest extends BaseSlIntegrationTest {

    @Autowired private CodeAutoValueStore store;
    @Autowired private SlVersionService versionService;
    @Autowired private CodeMappingRepository codeMappingRepository;
    @Autowired private CodeValueRepository codeValueRepository;
    @Autowired private CodeCollectionRepository codeCollectionRepository;
    @Autowired private CodeAutoValueRepository codeAutoValueRepository;

    private CodeMapping mapping;

    @BeforeEach
    void setUp() {
        Long universeId = universeIdFor(1);
        versionService.createVersionForUniverse(universeId, "initial main");
        Long branchId = versionService.createBranchForUniverse(universeId,
                "cm-page-" + UUID.randomUUID().toString().substring(0, 6), "page", "tester").getVersionId();
        mapping = codeMappingRepository.saveAndFlush(CodeMapping.builder()
                .columnHint("PRODUCT_CODE").collectionQuery("SELECT name, code_value FROM product")
                .collectionOperatorUserId("admin").universeId(universeId).versionId(branchId).build());
        CodeCollection collection = codeCollectionRepository.saveAndFlush(CodeCollection.builder()
                .universeId(universeId).queryFingerprint(CodeAutoValueStore.fingerprintOf(mapping)).build());
        for (int i = 0; i < 25; i++) {
            codeAutoValueRepository.save(CodeAutoValue.builder().collectionId(collection.getId())
                    .name(String.format("상품%02d", i)).codeValue(String.format("0121131%04d", i)).build());
        }
        codeAutoValueRepository.flush();
        codeValueRepository.saveAndFlush(CodeValue.builder().codeMappingId(mapping.getId())
                .name("상품03").codeValue("MANUAL03").build());
        codeValueRepository.saveAndFlush(CodeValue.builder().codeMappingId(mapping.getId())
                .name("사회초년생적금").codeValue("01511810026").build());
    }

    @Test
    void 페이지는_요청한_크기만_싣고_직접_입력_값이_앞에_선다() {
        CodeValuePageDto first = store.valuePage(mapping, null, null, 0, 10);

        assertThat(first.getItems()).hasSize(10);
        assertThat(first.getTotal()).isEqualTo(27);
        assertThat(first.getItems().subList(0, 2)).extracting(CodeValueDto::getSource)
                .containsOnly(CodeAutoValueStore.MANUAL);
        assertThat(first.getItems().subList(2, 10)).extracting(CodeValueDto::getSource)
                .containsOnly(CodeAutoValueStore.AUTO);
        // 수기 2 + 수집 25 - 가려진 수집 1
        assertThat(first.getLiveCount()).isEqualTo(26);
        assertThat(first.getManualCount()).isEqualTo(2);
    }

    @Test
    void 페이지를_끝까지_넘기면_모든_행이_한_번씩_나온다() {
        List<String> seen = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            store.valuePage(mapping, null, null, page, 10).getItems()
                    .forEach(v -> seen.add(v.getSource() + ":" + v.getCodeValue()));
        }
        assertThat(seen).hasSize(27).doesNotHaveDuplicates();
        assertThat(store.valuePage(mapping, null, null, 3, 10).getItems()).isEmpty();
    }

    @Test
    void 가려진_수집_값은_가린_직접_입력_값의_코드를_싣는다() {
        CodeValuePageDto page = store.valuePage(mapping, "상품03", null, 0, 10);

        assertThat(page.getItems()).extracting(CodeValueDto::getSource, CodeValueDto::getCodeValue, CodeValueDto::getShadowedBy)
                .containsExactly(
                        tuple(CodeAutoValueStore.MANUAL, "MANUAL03", null),
                        tuple(CodeAutoValueStore.AUTO, "01211310003", "MANUAL03"));
    }

    @Test
    void 목록의_값_수는_지금_쓰는_값과_같다() {
        CodeMapping manualOnly = codeMappingRepository.saveAndFlush(CodeMapping.builder()
                .columnHint("BRANCH_CODE").universeId(mapping.getUniverseId()).versionId(mapping.getVersionId()).build());
        codeValueRepository.saveAndFlush(CodeValue.builder().codeMappingId(manualOnly.getId())
                .name("본점").codeValue("001").build());

        Map<Long, CodeAutoValueStore.ValueCounts> counts = store.valueCounts(List.of(mapping, manualOnly));
        Map<Long, List<CodeValueDto>> values = store.effectiveValues(List.of(mapping, manualOnly));

        // 수기 2 + 수집 25 - 가려진 수집 1
        assertThat(counts.get(mapping.getId())).isEqualTo(new CodeAutoValueStore.ValueCounts(2, 24));
        assertThat(counts.get(manualOnly.getId())).isEqualTo(new CodeAutoValueStore.ValueCounts(1, 0));
        for (CodeMapping m : List.of(mapping, manualOnly)) {
            List<CodeValueDto> live = values.get(m.getId());
            assertThat(counts.get(m.getId()).total()).isEqualTo(live.size());
            assertThat(counts.get(m.getId()).manual())
                    .isEqualTo(live.stream().filter(v -> CodeAutoValueStore.MANUAL.equals(v.getSource())).count());
        }
    }

    @Test
    void 거르기는_코드_글자와_출처로_서버가_하고_건수는_mapping_전체다() {
        CodeValuePageDto byCode = store.valuePage(mapping, "0026", null, 0, 10);
        assertThat(byCode.getItems()).extracting(CodeValueDto::getName).containsExactly("사회초년생적금");
        assertThat(byCode.getTotal()).isEqualTo(1);
        assertThat(byCode.getLiveCount()).isEqualTo(26);

        assertThat(store.valuePage(mapping, null, CodeAutoValueStore.MANUAL, 0, 10).getTotal()).isEqualTo(2);
        assertThat(store.valuePage(mapping, null, CodeAutoValueStore.AUTO, 0, 10).getTotal()).isEqualTo(25);
    }
}
