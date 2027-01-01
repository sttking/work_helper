package com.daquv.quvi.fixture;

import liquibase.Liquibase;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.h2.Driver;

import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * master changelog 를 적용한 H2(PostgreSQL 호환) 스키마 — JVM 에서 한 번만 만들어진다.
 *
 * <p>1700여 changeset 을 도는 적용은 ~30초라 매 빌드가 물기엔 비싸다. 그래서 결과 스키마를
 * {@code target/} 에 SQL 로 굽고 다음 빌드부터는 그걸 되살린다(~0.3초). 지문은 changelog 파일
 * 내용 + changelog 가 부르는 customChange 클래스 + liquibase/h2 version 이라, 무엇이 바뀌어도 다음 실행은
 * 다시 적용한다. CI 는 매 빌드 빈 {@code target/} 이라 스냅샷 없이 돈다 — 병렬로 도는 다른 클래스에 가려 빌드 시간엔
 * 드러나지 않으므로 CI 로 이어 주지 않는다.
 *
 * <p>계약:
 * <ul>
 *   <li>반환 커넥션은 호출자가 닫는다. 닫아도 DB 는 산다(DB_CLOSE_DELAY=-1).
 *   <li>스키마는 <b>공유</b>다 — DDL 로 바꾸지 말 것. INSERT 한 행도 다른 테스트에 보이므로
 *       "행이 없음"을 단언하는 테스트는 이 DB 를 쓰면 안 된다.
 *   <li>적용이 실패하면 매 호출이 같은 원인으로 다시 던진다 — 첫 호출자만 빨강이 되고
 *       나머지가 조용히 green 이 되면 잠금이 무력화된다.
 * </ul>
 *
 * <p>⚠️ 스냅샷은 <b>H2 가 자기 SCRIPT 출력을 되읽는 것</b>이라 재현되는 건 스키마이지
 * changeset 실행이 아니다. changelog 자체가 실행 가능한지는 지문이 바뀐 실행에서만 검증된다 —
 * 즉 changeset 을 건드린 사람이 그 값을 치른다. 지문에서 파일을 빼지 말 것.
 */
public final class AppliedChangelog {

    private static final String MASTER = "db/changelog/db.changelog-master.xml";
    private static final String CHANGELOG_ROOT = "db/changelog";
    private static final Pattern CUSTOM_CHANGE = Pattern.compile("<customChange\\s+class=\"([^\"]+)\"");

    private AppliedChangelog() {
    }

    /** 배포 기본 context — FK 포함 전량 적용. */
    public static Connection open() throws Exception {
        return DefaultContext.SCHEMA.connect();
    }

    // holder 클래스 = JVM 이 보장하는 1회 초기화. 테스트가 병렬로 돌아도 적용은 한 번이다.
    private static final class DefaultContext {
        static final Schema SCHEMA = Schema.build("applied_changelog");
    }

    private record Schema(String url, Exception failure) {

        static Schema build(String dbName) {
            String url = "jdbc:h2:mem:" + dbName + ";DB_CLOSE_DELAY=-1;MODE=PostgreSQL";
            Path snapshot = snapshotPath();
            try {
                if (snapshot != null && Files.exists(snapshot) && restored(url, snapshot)) {
                    return new Schema(url, null);
                }
                applyChangelog(url);
                if (snapshot != null) {
                    dump(url, snapshot);
                }
                return new Schema(url, null);
            } catch (Exception applyFailed) {
                return new Schema(url, applyFailed);
            }
        }

        Connection connect() throws Exception {
            if (failure != null) {
                throw new IllegalStateException(
                        "master changelog 적용 실패 (" + url + ")", failure);
            }
            return DriverManager.getConnection(url, "sa", "");
        }

        private static void applyChangelog(String url) throws Exception {
            LiquibaseApply.serialized(() -> {
                // Liquibase.close() 가 Database→JDBC connection 까지 닫으므로 적용은 격리된 커넥션에서 한다.
                try (Connection conn = DriverManager.getConnection(url, "sa", "")) {
                    Database database = DatabaseFactory.getInstance()
                            .findCorrectDatabaseImplementation(new JdbcConnection(conn));
                    try (Liquibase liquibase = new Liquibase(
                            MASTER, new ClassLoaderResourceAccessor(), database)) {
                        liquibase.update("");
                    }
                }
            });
        }

        /** 되살리기 성공 여부. 실패하면 반쯤 실린 스키마를 비우고 스냅샷을 버려 전량 적용으로 떨어진다. */
        private static boolean restored(String url, Path snapshot) throws Exception {
            try (Connection conn = DriverManager.getConnection(url, "sa", "");
                 Statement st = conn.createStatement()) {
                try {
                    st.execute("RUNSCRIPT FROM '" + literal(snapshot) + "'");
                    return true;
                } catch (Exception corrupt) {
                    st.execute("DROP ALL OBJECTS");
                    Files.deleteIfExists(snapshot);
                    return false;
                }
            }
        }

        private static void dump(String url, Path snapshot) throws Exception {
            // 여러 agent 가 같은 워킹트리를 공유한다 — 다른 JVM 이 반쯤 쓰인 파일을 읽지 않도록
            // 임시 파일에 굽고 원자적으로 옮긴다.
            Path temp = Files.createTempFile(snapshot.getParent(), "snapshot", ".sql");
            try (Connection conn = DriverManager.getConnection(url, "sa", "");
                 Statement st = conn.createStatement()) {
                st.execute("SCRIPT TO '" + literal(temp) + "'");
            }
            Files.move(temp, snapshot, StandardCopyOption.ATOMIC_MOVE);
        }

        /** 캐시를 쓸 수 없는 환경(예: jar 안의 changelog)이면 null — 전량 적용으로 돈다. */
        private static Path snapshotPath() {
            try {
                Path dir = Paths.get("target", "liquibase-snapshot");
                Files.createDirectories(dir);
                return dir.resolve(fingerprint() + ".sql");
            } catch (Exception cachingUnavailable) {
                return null;
            }
        }

        private static String fingerprint() throws Exception {
            URL root = AppliedChangelog.class.getClassLoader().getResource(CHANGELOG_ROOT);
            Path dir = Paths.get(Objects.requireNonNull(root).toURI());
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            // 생성기 version 도 지문에 넣는다 — 같은 changelog 라도 liquibase 가 바뀌면 DDL 이 달라진다.
            sha.update(version(Liquibase.class));
            sha.update(version(Driver.class));
            Set<String> customChanges = new TreeSet<>();
            try (Stream<Path> files = Files.walk(dir)) {
                for (Path file : (Iterable<Path>) files.filter(Files::isRegularFile).sorted()::iterator) {
                    byte[] content = Files.readAllBytes(file);
                    sha.update(dir.relativize(file).toString().getBytes(StandardCharsets.UTF_8));
                    sha.update(content);
                    CUSTOM_CHANGE.matcher(new String(content, StandardCharsets.UTF_8))
                            .results().forEach(m -> customChanges.add(m.group(1)));
                }
            }
            // customChange 클래스도 적용의 입력이다 — 빼면 클래스를 지우거나 고쳐도 옛 스냅샷이 되살아나 적용 실패를 못 본다.
            // 그 클래스가 부르는 helper 는 넣지 않는다: 빈 DB 에선 옮길 행이 없어 helper 까지 닿지 않는다.
            ClassLoader loader = AppliedChangelog.class.getClassLoader();
            for (String name : customChanges) {
                sha.update(name.getBytes(StandardCharsets.UTF_8));
                try (InputStream bytes = loader.getResourceAsStream(name.replace('.', '/') + ".class")) {
                    if (bytes != null) {
                        sha.update(bytes.readAllBytes());
                    }
                }
            }
            return HexFormat.of().formatHex(sha.digest()).substring(0, 16);
        }

        private static byte[] version(Class<?> type) {
            return String.valueOf(type.getPackage().getImplementationVersion())
                    .getBytes(StandardCharsets.UTF_8);
        }

        private static String literal(Path path) {
            return path.toAbsolutePath().toString().replace("'", "''");
        }
    }
}
