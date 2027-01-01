package com.daquv.quvi.config.bootstrap;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.util.ClassUtils;

import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 기동 시 시퀀스 보정은 엔티티가 id 를 받는 시퀀스를 하나도 빠뜨리지 않는다. 손으로 적은 목록이 엔티티와
 * 묶여 있지 않아 새 테이블마다 조용히 빠졌고, 데이터 이관 뒤 빠진 테이블의 첫 insert 가 중복 키로 실패했다.
 */
class SequenceSyncCoversEveryEntitySequenceTest {

    @Test
    void everyEntitySequenceIsSyncedWithItsTableAndIdColumn() throws Exception {
        Set<String> declared = new TreeSet<>();
        for (SequenceSyncRunner.SeqInfo seq : SequenceSyncRunner.CORE_SEQUENCES) {
            declared.add(seq.tableName() + "." + seq.pkColumn() + " <- " + seq.sequenceName());
        }

        assertThat(declared).containsAll(entitySequences());
    }

    private static Set<String> entitySequences() throws Exception {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
        Set<String> out = new TreeSet<>();
        for (BeanDefinition bd : scanner.findCandidateComponents("com.daquv.quvi")) {
            Class<?> type = ClassUtils.forName(bd.getBeanClassName(), SequenceSyncCoversEveryEntitySequenceTest.class.getClassLoader());
            Table table = type.getAnnotation(Table.class);
            for (Field f : fieldsOf(type)) {
                GeneratedValue gv = f.getAnnotation(GeneratedValue.class);
                if (gv == null) continue;
                String sequence = sequenceOf(type, f, gv.generator());
                if (sequence == null) continue;
                Column column = f.getAnnotation(Column.class);
                String columnName = column != null && !column.name().isEmpty() ? column.name() : snake(f.getName());
                out.add(table.name() + "." + columnName + " <- " + sequence);
            }
        }
        return out;
    }

    private static String sequenceOf(Class<?> type, Field f, String generator) {
        Set<SequenceGenerator> candidates = new HashSet<>();
        if (f.getAnnotation(SequenceGenerator.class) != null) candidates.add(f.getAnnotation(SequenceGenerator.class));
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            if (c.getAnnotation(SequenceGenerator.class) != null) candidates.add(c.getAnnotation(SequenceGenerator.class));
        }
        return candidates.stream().filter(g -> g.name().equals(generator)).map(SequenceGenerator::sequenceName)
                .findFirst().orElse(null);
    }

    private static Set<Field> fieldsOf(Class<?> type) {
        Set<Field> fields = new HashSet<>();
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            fields.addAll(Set.of(c.getDeclaredFields()));
        }
        return fields;
    }

    private static String snake(String camel) {
        return camel.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase();
    }
}
