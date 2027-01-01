package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.SlVersionCopyRegistry.Entry;
import com.daquv.quvi.service.sl.SlVersionCopyRegistry.Policy;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — version 축을 타는 엔티티는 <b>빠짐없이</b> 복사 처분이 선언돼 있어야 한다.
 * 정량 invariant: 미선언 = 0.
 *
 * <p>이 잠금이 필요한 이유는 실패가 조용하기 때문이다. version 복사에서 빠진 테이블은 예외를 던지지
 * 않고 그냥 새 version 에 없다 — RLS 가 branch fork/merge/partialMerge/revert 마다 통째로 사라지면서도
 * 오래 발견되지 않았다. 복사가 테이블마다 같은 모양(INSERT ... SELECT)이 되면서 "전부 훑었나" 를
 * 기계가 물을 수 있게 됐고, 그 질문을 여기서 빌드에 건다.
 *
 * <p>복사하지 <b>않는</b> 것도 통과 조건이 아니다 — 이유를 적어야 한다. "안 옮긴다" 가 판단이었는지
 * 누락이었는지는 나중에 구별되지 않는다.
 *
 * Rule: SL-I36
 */
class SlVersionCopyCoverageTest {

    private static final Path ENTITY_DIR =
            Paths.get("src/main/java/com/daquv/quvi/entity");

    @Test
    @DisplayName("property — version_id 를 가진 엔티티는 전부 복사 레지스트리에 선언돼 있다")
    void everyVersionScopedEntityIsDeclared() throws Exception {
        Set<Class<?>> declared = new LinkedHashSet<>();
        for (Entry entry : SlVersionCopyRegistry.ENTRIES) {
            assertThat(declared.add(entry.entity()))
                    .as("%s 가 레지스트리에 두 번 선언됐다", entry.entity().getSimpleName())
                    .isTrue();
        }

        List<String> missing = new ArrayList<>();
        for (Class<?> entity : versionScopedEntities()) {
            if (!declared.contains(entity)) {
                missing.add(entity.getSimpleName());
            }
        }

        assertThat(missing)
                .as("version_id 를 가진 엔티티가 복사 레지스트리에 없다 — 이 테이블은 Branch 를 만들거나"
                        + " merge 할 때마다 조용히 비워진다. SlVersionCopyRegistry 에 처분을 적을 것")
                .isEmpty();
    }

    @Test
    @DisplayName("property — 복사하지 않기로 한 테이블은 이유가 적혀 있다")
    void nonCopiedTablesCarryAReason() {
        List<String> unexplained = SlVersionCopyRegistry.ENTRIES.stream()
                .filter(e -> e.policy() != Policy.SQL)
                .filter(e -> e.reason() == null || e.reason().isBlank())
                .map(e -> e.entity().getSimpleName())
                .toList();

        assertThat(unexplained)
                .as("SQL 복사가 아닌 처분에는 이유가 필요하다 — 판단이었는지 누락이었는지가"
                        + " 나중에 구별되지 않는다")
                .isEmpty();
    }

    @Test
    @DisplayName("property — SQL 복사 대상은 version_id 를 포함한 컬럼 목록이 뽑힌다")
    void sqlCopyTablesExposeTheirColumns() {
        for (Entry entry : SlVersionCopyRegistry.ENTRIES) {
            if (entry.policy() != Policy.SQL) continue;
            List<String> columns = SlVersionDataCopyService.mappedColumns(entry.entity());
            assertThat(columns)
                    .as("%s 의 복사 컬럼", entry.entity().getSimpleName())
                    .contains("version_id")
                    .doesNotHaveDuplicates();
            assertThat(SlVersionDataCopyService.tableOf(entry.entity())).isNotBlank();
        }
    }

    @Test
    @DisplayName("property — 복사 문장은 INSERT 와 SELECT 의 열 수가 같고 version 만 갈아 끼운다")
    void copyStatementSubstitutesOnlyTheVersionColumn() {
        for (Entry entry : SlVersionCopyRegistry.ENTRIES) {
            if (entry.policy() != Policy.SQL) continue;
            String sql = SlVersionDataCopyService.copyStatement(entry);
            String label = entry.entity().getSimpleName();

            List<String> insertCols = columnsBetween(sql, " (", ") SELECT ");
            List<String> selectCols = columnsBetween(sql, ") SELECT ", " FROM ");

            assertThat(selectCols)
                    .as("%s — INSERT 와 SELECT 의 열 수가 어긋나면 값이 한 칸씩 밀려 들어간다", label)
                    .hasSameSizeAs(insertCols);
            assertThat(selectCols.get(insertCols.indexOf("version_id")))
                    .as("%s — 대상 version 파라미터가 version_id 자리에 와야 한다", label)
                    .isEqualTo("?1");
            assertThat(selectCols.stream().filter(c -> c.equals("?1")).count())
                    .as("%s — 갈아 끼우는 열은 version_id 하나뿐이다", label)
                    .isEqualTo(1L);
            assertThat(sql)
                    .as("%s — 원본 version 은 파라미터로만 들어간다", label)
                    .contains("WHERE version_id = ?2");
            // 복사 중 id 를 발급하지 않는 것이 이 설계의 요점이다 — nextval 이 끼면 벤더 종속이 되고
            // 논리 id 보존도 깨진다.
            assertThat(sql.toLowerCase())
                    .as("%s — 복사 문장에 시퀀스 채번이 있으면 안 된다", label)
                    .doesNotContain("nextval").doesNotContain("next value");
        }
    }

    private static List<String> columnsBetween(String sql, String open, String close) {
        int from = sql.indexOf(open) + open.length();
        int to = sql.indexOf(close, from);
        return List.of(sql.substring(from, to).split(",\\s*"));
    }

    /** 소스 트리에서 {@code @Entity} + {@code version_id} 컬럼을 가진 클래스를 찾는다. */
    private static List<Class<?>> versionScopedEntities() throws Exception {
        List<Class<?>> found = new ArrayList<>();
        try (Stream<Path> files = Files.list(ENTITY_DIR)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String simpleName = file.getFileName().toString().replace(".java", "");
                Class<?> type;
                try {
                    type = Class.forName("com.daquv.quvi.entity." + simpleName);
                } catch (ClassNotFoundException e) {
                    continue;   // package-private helper 나 enum 파일명 불일치
                }
                if (!type.isAnnotationPresent(Entity.class)) continue;
                if (hasVersionIdColumn(type)) found.add(type);
            }
        }
        assertThat(found)
                .as("엔티티 스캔이 아무것도 못 찾았다 — 경로(%s)가 틀렸을 가능성", ENTITY_DIR)
                .isNotEmpty();
        return found;
    }

    private static boolean hasVersionIdColumn(Class<?> type) {
        for (Field field : type.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) continue;
            Column column = field.getAnnotation(Column.class);
            if (column != null && "version_id".equals(column.name())) return true;
        }
        return false;
    }
}
