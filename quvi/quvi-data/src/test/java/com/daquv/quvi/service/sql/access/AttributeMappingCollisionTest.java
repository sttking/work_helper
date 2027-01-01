package com.daquv.quvi.service.sql.access;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.daquv.quvi.dto.attribute.AttributeMappingDto;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UniverseConfigRows;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — 속성 이름 매핑의 겹침은 <b>저장 시점</b>에 막힌다.
 *
 * <p>잠그는 주장: 정규화 후 한 키로 접히는 두 항목은 저장되지 않는다. 런타임 우선순위를 두면 틀린
 * 값이 조용히 이기고, 이 domain 에서 틀리는 방향은 더 많이 보이는 쪽일 수 있다.
 *
 * <p>느슨한 비교(표기 무시)를 받쳐 주는 것이 이 거부다 — 두 속성이 같은 키로 접히지 않는다고
 * 보장돼야 규칙이 어느 표기로 적혀도 엉뚱한 속성에 붙지 않는다.
 *
 * <p>함께 잠그는 주장: 쓸 이름은 어느 표기로 들어와도 camelCase 로 저장되고, 받는 이름은 적힌 그대로 남는다.
 *
 * Rule: AS-C5, AS-I3a
 */
@ExtendWith(MockitoExtension.class)
class AttributeMappingCollisionTest {

    private final Map<Long, UniverseConfig> rows = new HashMap<>();

    @Mock
    private CheckpointVersionService versions;

    @Mock
    private NamedLock namedLock;

    private AttributeMappingService service;

    @BeforeEach
    void setUp() {
        service = new AttributeMappingService(UniverseConfigRows.inMemory(rows), new ObjectMapper(), versions, namedLock);
    }

    private String stored() {
        UniverseConfig row = rows.get(UniverseConfig.DEPLOYMENT_ROW_ID);
        return row == null ? null : row.getAttributeMapping();
    }

    @Test
    void 표기만_다른_두_항목은_저장되지_않는다() {
        AttributeMappingDto dto = new AttributeMappingDto(List.of(
                new AttributeMappingDto.Entry("deptCd", "deptCd", false),
                new AttributeMappingDto.Entry("dept_cd", "department", false)));

        assertThatThrownBy(() -> service.save(dto))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("받는 이름이 겹칩니다");
        assertThat(stored()).isNull();
    }

    @Test
    void 쓸_이름이_겹쳐도_저장되지_않는다() {
        AttributeMappingDto dto = new AttributeMappingDto(List.of(
                new AttributeMappingDto.Entry("dept", "deptCd", false),
                new AttributeMappingDto.Entry("organization", "dept_cd", false)));

        assertThatThrownBy(() -> service.save(dto))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("쓸 이름이 겹칩니다");
    }

    @Test
    void 겹치지_않는_매핑은_저장된다() {
        AttributeMappingDto dto = new AttributeMappingDto(List.of(
                new AttributeMappingDto.Entry("dept_cd", "deptCd", false),
                new AttributeMappingDto.Entry("groups", "groups", true)));

        assertThat(service.save(dto).entries()).hasSize(2);
        assertThat(stored()).contains("\"groups\"");
    }

    @Test
    void 쓸_이름은_camelCase_로_접혀_저장되고_받는_이름은_그대로다() {
        AttributeMappingDto dto = new AttributeMappingDto(List.of(
                new AttributeMappingDto.Entry("dept_cd", "dept_cd", false),
                new AttributeMappingDto.Entry("EMP-NO", "EMP_NO", false),
                new AttributeMappingDto.Entry("http://idp.example/claims/groups", "Group-Ids", true),
                new AttributeMappingDto.Entry("userId", " userId ", false)));

        AttributeMappingDto saved = service.save(dto);

        assertThat(saved.entries()).extracting(AttributeMappingDto.Entry::name)
                .containsExactly("deptCd", "empNo", "groupIds", "userId");
        assertThat(saved.entries()).extracting(AttributeMappingDto.Entry::source)
                .containsExactly("dept_cd", "EMP-NO", "http://idp.example/claims/groups", "userId");
        assertThat(stored()).contains("\"name\":\"deptCd\"").doesNotContain("\"name\":\"dept_cd\"");
    }

    @Test
    void 매핑에_없는_이름은_그대로_통과한다() {
        // 제품이 이름을 예약하지 않는다 — 운영자가 쓰는 이름을 여기서 고를 이유가 없다.
        Map<String, Object> renamed = service.applyNames(Map.of("teamCd", "T1"));

        assertThat(renamed).containsEntry("teamCd", "T1");
    }

    @Test
    void 바꾼_이름이_같이_실려_온_이름과_겹치면_순서와_무관하게_둘_다_버린다() {
        rows.put(UniverseConfig.DEPLOYMENT_ROW_ID, UniverseConfig.builder().universeId(UniverseConfig.DEPLOYMENT_ROW_ID)
                .attributeMapping("{\"entries\":[{\"source\":\"orgCode\",\"name\":\"deptCd\",\"list\":false}]}").build());

        Map<String, Object> orgFirst = new LinkedHashMap<>();
        orgFirst.put("orgCode", "A");
        orgFirst.put("deptCd", "B");
        Map<String, Object> deptFirst = new LinkedHashMap<>();
        deptFirst.put("deptCd", "B");
        deptFirst.put("orgCode", "A");
        Map<String, Object> withOther = new LinkedHashMap<>(orgFirst);
        withOther.put("teamCd", "T1");

        assertThat(service.applyNames(orgFirst)).isEmpty();
        assertThat(service.applyNames(deptFirst)).isEmpty();
        assertThat(service.applyNames(withOther)).containsOnlyKeys("teamCd");
    }
}
