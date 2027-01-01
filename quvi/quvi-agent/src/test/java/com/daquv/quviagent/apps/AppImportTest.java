package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.daquv.quviagent.identity.IdentityVerifier;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * boundary — 시작할 때 import-dir 의 앱이 저장소로 들어가 목록과 번들 읽기로 나오고, 깨진 앱은 그 앱만 건너뛰어 시작이 성공한다.
 * 디렉터리의 pre-built 모양(앱 + 공유 _kit/)은 quring-web 이 같은 파일에 내는 해시와 같은 해시가 된다.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AppImportTest {

    /** 같은 파일을 계약 글만 보고 따로 구현한(파이썬 hashlib) 값 — quring-web 의 AppBundle#hashOf 가 내는 값과 같다. */
    private static final String HELLO_HASH = "6627bfdaf7827bc605204d47ca9ff48e8768ee1632c55c78b70ecd55f42558ab";

    private static final Path DIR = prepare();

    @TestConfiguration
    static class Identity {
        @Bean
        @Primary
        IdentityVerifier testIdentityVerifier() {
            return AppDirs.verifier();
        }
    }

    @DynamicPropertySource
    static void importDir(DynamicPropertyRegistry registry) {
        registry.add("quvi.apps.import-dir", DIR::toString);
    }

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AppImporter importer;
    @Autowired
    private ObjectMapper json;

    private static Path prepare() {
        try {
            Path root = Files.createTempDirectory("apps-import");
            Path fixture = Paths.get("src/test/resources/app-import-fixture");
            try (Stream<Path> files = Files.walk(fixture)) {
                for (Path file : files.filter(Files::isRegularFile).toList()) {
                    Path target = root.resolve(fixture.relativize(file));
                    Files.createDirectories(target.getParent());
                    Files.copy(file, target);
                }
            }
            AppDirs.app(root, "broken", "Broken");
            AppDirs.write(root.resolve("broken/manifest.json"), "{not json");
            AppDirs.app(root, "mismatch", "Mismatch");
            AppDirs.write(root.resolve("mismatch/manifest.json"), "{\"id\":\"someone-else\",\"name\":\"M\"}");
            AppDirs.app(root, "withpng", "With png");
            Files.write(root.resolve("withpng/logo.png"), new byte[] {(byte) 0x89, 'P', 'N', 'G', 0, 1});
            Path secret = Files.createTempFile("outside", ".txt");
            Files.writeString(secret, "outside the directory");
            AppDirs.app(root, "escape", "Escape");
            Files.createSymbolicLink(root.resolve("escape/leak.txt"), secret);
            Path outsideDir = Files.createTempDirectory("outside-dir");
            AppDirs.app(outsideDir, "linked", "Linked");
            Files.createSymbolicLink(root.resolve("linked"), outsideDir.resolve("linked"));
            return root;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private JsonNode read(String path, String auth) throws Exception {
        var request = get(path);
        if (auth != null) {
            request.header("Authorization", auth);
        }
        MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus()).as(path).isEqualTo(200);
        return json.readTree(response.getContentAsString());
    }

    @Test
    void anAppInTheDirectoryIsImportedAtStartupAndServedByHashAndOnlyTheGoodOneIsThere() throws Exception {
        JsonNode list = read("/api/apps", AppDirs.ADA);

        assertThat(list.path("items")).hasSize(1);
        JsonNode hello = list.path("items").get(0);
        assertThat(hello.path("id").asText()).isEqualTo("hello");
        assertThat(hello.path("name").asText()).isEqualTo("Hello");
        assertThat(hello.path("bundleHash").asText()).isEqualTo(HELLO_HASH);

        // 내부 호출 — 신원 없이 해시만으로 읽는다.
        JsonNode bundle = read("/api/app-bundles/" + HELLO_HASH, null);
        assertThat(bundle.path("hash").asText()).isEqualTo(HELLO_HASH);
        assertThat(bundle.path("files").path("index.html").asText()).isEqualTo("<p>안녕 hello</p>");
        assertThat(bundle.path("files").path("_kit/tokens.css").asText()).isEqualTo(":root{--c:#123}");
        assertThat(bundle.path("files").has("manifest.json")).isTrue();
    }

    @Test
    void importingTheSameDirectoryAgainAddsNothing() {
        int apps = jdbc.queryForObject("SELECT COUNT(*) FROM quring_app", Integer.class);
        int pieces = jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store WHERE entity_type = 'app_bundle'", Integer.class);

        List<String> report = importer.importAll(DIR);

        assertThat(report).anySatisfy(line -> assertThat(line).contains("hello").contains("unchanged"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app", Integer.class)).isEqualTo(apps);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store WHERE entity_type = 'app_bundle'", Integer.class))
                .isEqualTo(pieces);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app_bundle", Integer.class)).isEqualTo(1);
    }

    @Test
    void everyBrokenAppIsSkippedWithOneLineAndNothingOfItIsStored() {
        List<String> report = importer.importAll(DIR);
        List<String> skipped = new ArrayList<>();
        report.stream().filter(line -> line.contains("skipped")).forEach(skipped::add);

        assertThat(skipped).hasSize(5);
        assertThat(skipped).anySatisfy(line -> assertThat(line).contains(" broken ").contains("JSON"));
        assertThat(skipped).anySatisfy(line -> assertThat(line).contains(" mismatch ").contains("directory name"));
        assertThat(skipped).anySatisfy(line -> assertThat(line).contains(" withpng ").contains("logo.png"));
        assertThat(skipped).anySatisfy(line -> assertThat(line).contains(" escape ").contains("leak.txt"));
        assertThat(skipped).anySatisfy(line -> assertThat(line).contains(" linked ").contains("symbolic link"));
        assertThat(skipped).allSatisfy(line -> assertThat(line).doesNotContain("outside the directory"));
        assertThat(jdbc.queryForList("SELECT app_id FROM quring_app", String.class)).containsExactly("hello");
    }
}
