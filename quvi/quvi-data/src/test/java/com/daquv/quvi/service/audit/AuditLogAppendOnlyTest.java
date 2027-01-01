package com.daquv.quvi.service.audit;

import com.daquv.quvi.repository.AuditLogRepository;
import com.daquv.quvi.repository.AuditLogRetentionRepository;
import org.springframework.data.jpa.repository.Query;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Audit Log은 쌓기만 한다.
 *
 * <p>잠그는 주장: <b>Audit Log을 고치거나 지우는 연산이 존재하지 않는다.</b> "안 고치기로 한다" 는
 * 약속으로 두면 다음 정비자가 그 약속을 모른 채 정리 코드를 짜는데, 그 코드는 리뷰에서 이상해
 * 보이지 않는다. 연산 자체가 없어야 그 코드를 쓸 방법이 없다.
 *
 * <p>단 하나의 예외가 보관 기간 정리다 — 줄을 고치지는 못하고 <b>나이로만</b> 지운다. 그 길은 {@link AuditLogRetentionRepository}
 * 한 곳이고, 지우는 문장이 {@code logged_at} 조건을 품은 것까지 이 시험이 잠근다.
 *
 * <p>그래서 이 시험은 저장소가 {@code JpaRepository} 를 상속하지 않는 것까지 본다 — 상속하는 순간
 * {@code delete}·{@code deleteAll} 이 딸려 온다. 저장소를 비켜 가는 쓰기 — native UPDATE·DELETE, JPQL 벌크 쓰기, 행을
 * 고치는 changeset — 도 같은 정리 코드라, 표 이름이 매핑과 시퀀스 맞춤 밖에 나오지 않는 것까지 본다.
 *
 * Rule: AU-I1
 */
class AuditLogAppendOnlyTest {

    private static final List<String> FORBIDDEN = List.of("delete", "remove", "update", "truncate");

    private static final String TABLE = "quvi_audit_log";
    private static final Path MAIN_JAVA = Paths.get("src/main/java");
    private static final Path CHANGELOG = Paths.get("src/main/resources/db/changelog");
    // 표 이름을 적어도 되는 곳 — 엔티티 매핑, 저장소 설명, 시퀀스를 MAX(id) 에 맞추는 기동 단계(읽기만 한다).
    private static final Set<String> MAY_NAME_THE_TABLE =
            Set.of("AuditLog.java", "AuditLogRepository.java", "SequenceSyncRunner.java");
    // 나이로만 지우는 길 — 보관 기간 정리가 쓴다.
    private static final String RETENTION_REPOSITORY = "AuditLogRetentionRepository.java";
    private static final Pattern JPQL_WRITE =
            Pattern.compile("\\b(UPDATE|DELETE\\s+FROM|DELETE)\\s+AuditLog\\b");
    private static final Pattern CHANGESET_WRITE = Pattern.compile(
            "<(update|delete)\\b[^>]*tableName=\"" + TABLE + "\"|\\b(UPDATE|DELETE\\s+FROM|TRUNCATE\\s+TABLE)\\s+"
                    + TABLE + "\\b", Pattern.CASE_INSENSITIVE);

    @Test
    void 감사_기록을_지우거나_고치는_연산이_없다() {
        List<String> found = Arrays.stream(AuditLogRepository.class.getMethods())
                .map(Method::getName)
                .filter(name -> FORBIDDEN.stream()
                        .anyMatch(bad -> name.toLowerCase(Locale.ROOT).contains(bad)))
                .toList();

        assertThat(found)
                .as("Audit Log 저장소에 쓰기 취소 연산이 생겼다. 그 연산이 있으면 이 표는 기록이 아니다.")
                .isEmpty();
    }

    @Test
    void 저장소를_비켜_감사_기록을_고쳐_쓰는_코드가_없다() {
        List<String> found = sources(MAIN_JAVA, ".java").filter(file -> {
            String source = read(file);
            return source.contains(TABLE) && !MAY_NAME_THE_TABLE.contains(file.getFileName().toString())
                    || JPQL_WRITE.matcher(source).find() && !RETENTION_REPOSITORY.equals(file.getFileName().toString());
        }).map(Path::toString).toList();

        assertThat(found)
                .as("Audit Log 표를 저장소 밖에서 이름으로 부르거나 JPQL 로 고쳐 쓰는 코드가 생겼다. 지난 줄의 뜻이 바뀌었으면"
                        + " 줄을 고치지 말고 읽을 때 옛 값을 함께 읽는다.")
                .isEmpty();
    }

    @Test
    void 지우는_길은_나이_조건을_품은_한_문장뿐이다() {
        List<String> writes = Arrays.stream(AuditLogRetentionRepository.class.getMethods())
                .map(method -> method.getAnnotation(Query.class))
                .filter(query -> query != null && JPQL_WRITE.matcher(query.value()).find())
                .map(Query::value).toList();

        assertThat(writes).as("보관 기간 정리 저장소의 쓰기는 지우는 문장 하나다").hasSize(1);
        assertThat(writes.get(0)).as("지우는 문장이 나이 조건 없이 아이디만 받으면 아무 줄이나 지우는 길이 된다")
                .startsWith("DELETE FROM AuditLog").contains("a.loggedAt < :cutoff").doesNotContain(" OR ");
    }

    @Test
    void 감사_기록의_행을_고치는_changeset_이_없다() {
        List<String> found = sources(CHANGELOG, ".xml")
                .filter(file -> CHANGESET_WRITE.matcher(read(file)).find())
                .map(Path::toString).toList();

        assertThat(found).as("Audit Log 의 행을 고치거나 지우는 changeset 이 생겼다.").isEmpty();
    }

    private static Stream<Path> sources(Path root, String suffix) {
        assertThat(Files.isDirectory(root)).as(root + " 가 없다 — 모듈 디렉터리에서 돌려야 한다").isTrue();
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(p -> p.toString().endsWith(suffix)).toList().stream();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
