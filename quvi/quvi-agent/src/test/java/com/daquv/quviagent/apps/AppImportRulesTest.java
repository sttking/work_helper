package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.identity.PersonKey;
import com.fasterxml.jackson.databind.ObjectMapper;

import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;

/**
 * invariant — 디렉터리 가져오기는 해시로 멱등하다(같은 내용은 건너뛰고 다른 내용은 새 해시로 갱신), 여러 인스턴스가 동시에 가져와도
 * 한 번만 적용되고, 배포 소유 앱은 체인을 다시 돌려도 그대로다.
 */
@SpringBootTest
class AppImportRulesTest {

    @Autowired
    private AppStore store;
    @Autowired
    private AppStarters starters;
    @Autowired
    private AppLimits limits;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private DataSource dataSource;

    @TempDir
    Path dir;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM quring_app");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'app_bundle'");
        jdbc.update("DELETE FROM quring_app_bundle");
    }

    private AppImporter importer() {
        return new AppImporter(dir.toString(), store, limits, json);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    private String hashOf(String id) {
        return jdbc.queryForObject("SELECT bundle_hash FROM quring_app WHERE app_id = ?", String.class, id);
    }

    @Test
    void changedContentGetsANewHashAndTheRowFollowsIt() {
        AppDirs.app(dir, "notes", "Notes", "index.html", "v1");
        importer().importAll(dir);
        String first = hashOf("notes");

        AppDirs.write(dir.resolve("notes/index.html"), "v2");
        List<String> report = importer().importAll(dir);

        assertThat(report).anySatisfy(line -> assertThat(line).contains("notes").contains("updated"));
        assertThat(hashOf("notes")).isNotEqualTo(first);
        assertThat(count("quring_app")).isEqualTo(1);
        // 번들은 해시로 불변이다 — 옛 번들은 그대로 남아 이미 열린 화면이 옛 주소를 읽을 수 있다.
        assertThat(store.bundleFiles(first)).isPresent();
        assertThat(count("quring_app_bundle")).isEqualTo(2);
    }

    @Test
    void anAppWhoseIdWasTakenThroughTheApiIsLeftAloneByTheDirectory() {
        AppManifest manifest = AppManifest.of("notes", "From API", null, null, null, null);
        Bundle bundle = Bundle.of(Map.of("manifest.json", manifest.toBytes(json)), limits);
        store.putBundle(bundle);
        store.create(manifest, bundle.hash());
        AppDirs.app(dir, "notes", "From directory", "index.html", "x");

        List<String> report = importer().importAll(dir);

        assertThat(report).anySatisfy(line -> assertThat(line).contains("notes").contains("skipped").contains("API"));
        assertThat(hashOf("notes")).isEqualTo(bundle.hash());
    }

    @Test
    void anAppDeletedThroughTheApiIsNotBroughtBackByTheNextImport() {
        AppDirs.app(dir, "notes", "Notes", "index.html", "x");
        importer().importAll(dir);
        store.delete("notes");

        List<String> report = importer().importAll(dir);

        assertThat(report).anySatisfy(line -> assertThat(line).contains("notes").contains("skipped").contains("deleted"));
        assertThat(store.liveApps()).isEmpty();
    }

    @Test
    void aDirectoryOverTheLimitsSkipsOnlyThatApp() {
        AppDirs.app(dir, "small", "Small", "index.html", "x");
        AppDirs.app(dir, "large", "Large", "big.js", "x".repeat(100));
        AppImporter tight = new AppImporter(dir.toString(), store, new AppLimits(60, 1000, 10), json);

        List<String> report = tight.importAll(dir);

        assertThat(report).anySatisfy(line -> assertThat(line).contains(" large ").contains("skipped").contains("big.js"));
        assertThat(store.liveApps()).extracting(AppStore.View::id).containsExactly("small");
    }

    @Test
    void aDirectoryAppsStartersAreOfferedWhileItIsVisibleAndFollowTheFileWhenItChanges() {
        AppDirs.app(dir, "notes", "Notes", "index.html", "x");
        AppDirs.write(dir.resolve("notes/manifest.json"),
                "{\"id\":\"notes\",\"name\":\"Notes\",\"starters\":[\" 지난달 매출은? \",\"Second\"]}");
        AppDirs.app(dir, "secret", "Secret", "index.html", "x");
        AppDirs.write(dir.resolve("secret/manifest.json"),
                "{\"id\":\"secret\",\"name\":\"Secret\",\"needs\":{\"role\":\"x\"},\"starters\":[\"hidden\"]}");
        importer().importAll(dir);

        assertThat(starters.forPerson(new PersonKey("ada"))).containsExactly("지난달 매출은?", "Second");

        AppDirs.write(dir.resolve("notes/manifest.json"), "{\"id\":\"notes\",\"name\":\"Notes\",\"starters\":[\"Third\"]}");
        importer().importAll(dir);

        assertThat(starters.forPerson(new PersonKey("ada"))).containsExactly("Third");
    }

    @Test
    void aDirectoryAppWhoseStartersBreakTheLimitsIsSkippedWithTheReason() {
        AppDirs.app(dir, "notes", "Notes", "index.html", "x");
        AppDirs.write(dir.resolve("notes/manifest.json"),
                "{\"id\":\"notes\",\"name\":\"Notes\",\"starters\":[\"same\",\"same\"]}");

        List<String> report = importer().importAll(dir);

        assertThat(report).anySatisfy(line -> assertThat(line).contains("notes").contains("skipped").contains("starters"));
        assertThat(store.liveApps()).isEmpty();
    }

    @Test
    void aSymbolicLinkAnywhereInsideTheSharedKitSkipsEveryApp() throws IOException {
        AppDirs.app(dir, "notes", "Notes", "index.html", "x");
        Path outside = Files.createTempFile("kit-outside", ".css");
        Files.createDirectories(dir.resolve("_kit"));
        Files.createSymbolicLink(dir.resolve("_kit/tokens.css"), outside);

        List<String> report = importer().importAll(dir);

        assertThat(report).allSatisfy(line -> assertThat(line).contains("skipped").contains("_kit"));
        assertThat(store.liveApps()).isEmpty();
    }

    @Test
    void aMissingImportDirectoryIsOneLineNotAFailure() {
        List<String> report = importer().importAll(dir.resolve("nope"));

        assertThat(report).hasSize(1);
        assertThat(report.get(0)).contains("skipped");
    }

    @Test
    void severalInstancesImportingAtOnceApplyItOnce() throws Exception {
        AppDirs.app(dir, "notes", "Notes", "index.html", "x".repeat(9000));
        AppDirs.app(dir, "chat", "Chat", "index.html", "y");
        int instances = 8;
        ExecutorService pool = Executors.newFixedThreadPool(instances);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<List<String>>> runs = new ArrayList<>();
        for (int i = 0; i < instances; i++) {
            runs.add(pool.submit(() -> {
                go.await();
                return importer().importAll(dir);
            }));
        }
        go.countDown();
        List<String> lines = new ArrayList<>();
        for (Future<List<String>> run : runs) {
            lines.addAll(run.get());
        }
        pool.shutdown();

        assertThat(lines).filteredOn(line -> line.contains("imported (")).hasSize(2);
        assertThat(lines).noneMatch(line -> line.contains("skipped"));
        assertThat(count("quring_app")).isEqualTo(2);
        assertThat(count("quring_app_bundle")).isEqualTo(2);
        // 번들 글은 묶음마다 한 벌만 — 두 번 쓰이지 않았다(조각 번호가 겹치면 기본 키가 막는다).
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store WHERE entity_type = 'app_bundle'"
                + " AND entity_id = ? AND seq = 0", Integer.class, hashOf("notes"))).isEqualTo(1);
        assertThat(Collections.frequency(store.liveApps().stream().map(AppStore.View::id).toList(), "notes")).isEqualTo(1);
    }

    @Test
    void runningTheChainAgainOverFilledTablesLeavesTheAppsAndBundlesAsTheyWere() throws Exception {
        AppDirs.app(dir, "notes", "Notes", "index.html", "x".repeat(5000));
        importer().importAll(dir);
        String hash = hashOf("notes");
        int pieces = count("quring_text_store");

        try (var conn = dataSource.getConnection()) {
            Database database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(conn));
            database.setDatabaseChangeLogTableName("quring_databasechangelog");
            database.setDatabaseChangeLogLockTableName("quring_databasechangeloglock");
            Liquibase liquibase = new Liquibase("db/changelog/db.changelog-master.xml", new ClassLoaderResourceAccessor(), database);
            // 앱 표의 기록을 지워 다시 돌게 하고, 한 번 더 돌려 본다(제품 업그레이드가 체인을 다시 올리는 때와 같다).
            jdbc.update("DELETE FROM quring_databasechangelog WHERE id LIKE '%-quring-app%'");
            liquibase.update(new Contexts(), new LabelExpression());
            liquibase.update(new Contexts(), new LabelExpression());
        }

        assertThat(count("quring_app")).isEqualTo(1);
        assertThat(hashOf("notes")).isEqualTo(hash);
        assertThat(count("quring_text_store")).isEqualTo(pieces);
        assertThat(store.bundleFiles(hash).orElseThrow().get("index.html")).isEqualTo("x".repeat(5000));
    }
}
