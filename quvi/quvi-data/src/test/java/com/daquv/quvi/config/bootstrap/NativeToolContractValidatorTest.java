package com.daquv.quvi.config.bootstrap;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.repository.UniverseRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — native 도구 name-contract 세 자리 일치의 시행.
 *
 * <p>코드 두 다리(등록≡핸들러)는 컴파일러가 잠그므로 여기서는 데이터 다리를 잠근다:
 * (1) {@link ToolName} enum canonical ↔ seed manifest 동치(순수 static — seed 토글 무관, 부팅 전
 * 조기 신호), (2) 기동 검사가 name-contract 이름에 대응하는 ACTIVE 행 부재 시 fail-fast.</p>
 *
 * Rule: CTX-I12, CTX-I7
 */
class NativeToolContractValidatorTest {

    /** enum canonical 이름 == seed/tools.yaml 이름 (양방향). 한쪽만 바뀌면 빌드에서 즉시 드러난다. */
    @Test
    void enumCanonicalNames_matchSeedManifest_bothDirections() {
        Set<String> contract = new TreeSet<>(ToolName.canonicalNames());
        Set<String> seeded = new TreeSet<>(SeedManifest.readSeededToolNames());

        assertThat(seeded).as("seed manifest 로드 확인").isNotEmpty();
        assertThat(contract)
                .as("seed/tools.yaml ⊆ ToolName enum (seed 에 있는데 enum 등록 누락 감지)")
                .containsAll(seeded);
        assertThat(seeded)
                .as("ToolName enum canonical ⊆ seed/tools.yaml (enum 에 있는데 seed 누락 감지)")
                .containsAll(contract);
    }

    /** 기동 맞추기 전의 정의 다리 — DB 없이 호출되고, 지금 seed 와 name-contract 가 같으면 던지지 않는다. */
    @Test
    void seedMatchesContract_beforeSync_withoutDb() {
        assertThatCode(NativeToolContractValidator::verifySeedMatchesContract).doesNotThrowAnyException();
    }

    /** name-contract 이름 하나에 대응하는 ACTIVE quvi_tool 행이 없으면(rename 후 stale-seed) 부팅 실패. */
    @Test
    void bootFails_whenContractNameMissingActiveRow() {
        ToolMainRepository repo = mock(ToolMainRepository.class);
        UniverseRepository universes = mock(UniverseRepository.class);
        when(universes.count()).thenReturn(1L);
        List<String> active = ToolName.canonicalNames().stream()
                .filter(name -> !name.equals(ToolName.EXECUTE_SQL.wire()))   // ExecuteSql 만 누락
                .collect(Collectors.toList());
        when(repo.findToolNamesAcrossVersionsByStatus(PromptStatus.ACTIVE)).thenReturn(active);

        NativeToolContractValidator validator = new NativeToolContractValidator(repo, universes);

        assertThatThrownBy(() -> validator.verify())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(ToolName.EXECUTE_SQL.wire());
    }

    /** 모든 name-contract 이름이 ACTIVE 로 존재하면 부팅 통과. */
    @Test
    void bootPasses_whenAllContractNamesActive() {
        ToolMainRepository repo = mock(ToolMainRepository.class);
        UniverseRepository universes = mock(UniverseRepository.class);
        when(universes.count()).thenReturn(1L);
        List<String> active = List.copyOf(ToolName.canonicalNames());
        when(repo.findToolNamesAcrossVersionsByStatus(PromptStatus.ACTIVE)).thenReturn(active);

        NativeToolContractValidator validator = new NativeToolContractValidator(repo, universes);

        assertThatCode(() -> validator.verify()).doesNotThrowAnyException();
    }
}
