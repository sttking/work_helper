package com.daquv.quvi.service.agent;

import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.service.agent.WiringVersioning.WiringField;
import jakarta.persistence.Column;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — node 배선 행의 칸은 행의 자리(Universe·version·node)와 시각을 빼면 모두 version 을 따라
 * 다닌다. export·import·diff·merge 는 배선 칸 목록 하나를 돌므로, 늘어난 column 이 그 목록에 없으면 네 길에서 함께
 * 조용히 빠진다 — 여기서 깨진다.
 */
class WiringFieldsCoverNodeConfigTest {

    private static final Set<String> ROW_PLACE = Set.of("universeId", "versionId", "nodeType", "createdAt", "updatedAt");

    @Test
    void everyWiringColumnIsAWiringField() {
        Set<String> columns = Arrays.stream(NodeConfig.class.getDeclaredFields())
                .filter(f -> f.isAnnotationPresent(Column.class))
                .map(Field::getName)
                .filter(name -> !ROW_PLACE.contains(name))
                .collect(Collectors.toSet());
        Set<String> wiringFields = Arrays.stream(WiringField.values())
                .map(WiringField::key)
                .collect(Collectors.toSet());

        assertThat(wiringFields).isEqualTo(columns);
    }
}
