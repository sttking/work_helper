package com.daquv.quvi.controller;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.config.bootstrap.SeedPromptLanguage;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.service.agentcustomcontext.ProductSkills;
import com.daquv.quvi.service.mcp.server.McpCustomContext;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.info.BuildProperties;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * operator tools 의 Claude Code plugin 꾸러미 — 이 배포가 자기 버전의 꾸러미를 직접 낸다.
 *
 * <p>꾸러미는 operator tools 의 제품 skill 과 이 배포의 {@code /mcp/data} 연결 설정이다. GitHub 이나 인터넷에 닿지 않는 배포에서도
 * MCP 가 닿는 곳이면 이 주소에도 닿는다. 배포가 낸 것이라 도구 이름과 skill 이 늘 같은 버전이다.
 *
 * <p>인증 없이 연다 — 담긴 것이 제품 사용법과 MCP 주소뿐이고 고객 데이터도 비밀도 없다. 사용자는
 * {@code /plugin marketplace add <배포 주소>/plugins/marketplace.json} 으로 등록한다(Claude Code 는 이 주소를 HTTPS 로만 받는다).
 *
 * <p>함정: zip 은 같은 내용이면 같은 바이트여야 한다 — marketplace.json 이 싣는 sha256 과 내려받은 zip 이 다르면 Claude Code 가
 * 설치를 거절한다. 그래서 항목 시각을 고정하고 순서를 정해 둔다(instance 가 여럿이어도 같은 바이트다).
 */
@Slf4j
@RestController
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
public class QuviBotPluginController {

    public static final String PATH_MARKETPLACE = "/plugins/marketplace.json";
    public static final String PATH_ARCHIVE_PREFIX = "/plugins/quvibot-";

    static final String MARKETPLACE_NAME = "quvi";
    static final String PLUGIN_NAME = "quvibot";

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private final ObjectProvider<BuildProperties> buildProperties;
    private final String baseUrl;
    private final SeedPromptLanguage promptLanguage;

    public QuviBotPluginController(ObjectProvider<BuildProperties> buildProperties,
                                   PublicBaseUrl publicBaseUrl,
                                   SeedPromptLanguage promptLanguage) {
        this.buildProperties = buildProperties;
        this.promptLanguage = promptLanguage;
        this.baseUrl = publicBaseUrl.value();
    }

    @GetMapping(PATH_MARKETPLACE)
    public ResponseEntity<ObjectNode> marketplace() {
        byte[] zip = archive();
        ObjectNode root = MAPPER.createObjectNode();
        root.put("name", MARKETPLACE_NAME);
        root.put("description", "QUVI operator tools for this deployment");
        root.putObject("owner").put("name", "QUVI");
        ObjectNode entry = root.putArray("plugins").addObject();
        entry.put("name", PLUGIN_NAME);
        entry.put("description", "Operate and tune this QUVI deployment from your agent — the operator tools MCP "
                + "connection and its procedures");
        ObjectNode source = entry.putObject("source");
        source.put("source", "archive");
        source.put("url", baseUrl + PATH_ARCHIVE_PREFIX + version() + ".zip");
        source.put("sha256", HexFormat.of().formatHex(sha256(zip)));
        return ResponseEntity.ok().cacheControl(CacheControl.noCache()).contentType(MediaType.APPLICATION_JSON)
                .body(root);
    }

    /** 이름의 버전은 표시용이다 — 언제나 이 배포의 꾸러미를 낸다(옛 버전을 따로 들고 있지 않는다). */
    @GetMapping(PATH_ARCHIVE_PREFIX + "{version}.zip")
    public ResponseEntity<byte[]> archive(@PathVariable String version) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/zip")).body(archive());
    }

    byte[] archive() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            ObjectNode manifest = MAPPER.createObjectNode();
            manifest.put("name", PLUGIN_NAME);
            manifest.put("displayName", "QuviBot");
            manifest.put("version", version());
            manifest.put("description", "Operate and tune QUVI's NL2SQL from your agent — edit the Semantic Layer "
                    + "on a Branch, measure with an Eval Run, read traces and logs.");
            manifest.putObject("author").put("name", "QUVI");
            put(zip, ".claude-plugin/plugin.json", MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(manifest));

            ObjectNode mcp = MAPPER.createObjectNode();
            ObjectNode server = mcp.putObject("mcpServers").putObject("data");
            server.put("type", "http");
            server.put("url", baseUrl + McpServer.ENDPOINT_DATA);
            put(zip, ".mcp.json", MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(mcp));

            List<McpCustomContext.SkillFile> skills = McpCustomContext.skillFiles(
                    ProductSkills.forAgent(AgentType.BOT, promptLanguage.code()));
            for (McpCustomContext.SkillFile skill : skills) {
                put(zip, "skills/" + skill.name() + "/SKILL.md", skill.content());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    private static void put(ZipOutputStream zip, String name, String content) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setTime(0L);
        zip.putNextEntry(entry);
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private String version() {
        BuildProperties bp = buildProperties.getIfAvailable();
        return bp != null ? bp.getVersion() : "dev";
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
