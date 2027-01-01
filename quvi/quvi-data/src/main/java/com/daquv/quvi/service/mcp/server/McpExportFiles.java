package com.daquv.quvi.service.mcp.server;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

/**
 * 파일을 내는 도구({@link McpExportTools.FileSource} — 화면의 내려받기 도구와 Audit Log 내려받기)가 낸 {@code quvi-file://export/…}
 * 주소의 {@code resources/read} — 그 주소를 받은 사람만, 만료 전에 읽고, 읽을 때마다 그 사람으로 그 파일의 계산을 돌린다. 파일은
 * {@code blob}(base64) 한 덩어리다.
 *
 * <p>계약: 읽은 사람은 그 데이터 표면의 token 의 사람이다 — 주소는 대상 하나를 가리킬 뿐 권한이 아니다. 남의 주소·만료된 주소·위조한
 * 주소는 모두 없는 자원과 같은 답이고, 어느 쪽인지는 Audit Log 줄에만 남는다.
 */
@Slf4j
@Component
// 화면 도구를 끈 배포에도 선다 — Audit Log 내려받기는 그 설정과 상관없이 데이터 표면에 있다. 꺼진 배포의 주소는 그 내려받기의 것뿐이다.
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
public class McpExportFiles {

    public static final String SCHEME = "quvi-file://export/";

    /**
     * 한 번 읽는 파일의 상한 — 행 상한(내보내기 100,000 행, 넘으면 파일명에 {@code _first<상한>})과 따로, 응답 하나에 base64 로 싣는
     * 바이트다. 넘는 파일은 자르지 않고 거절한다: 끝이 잘린 CSV·xlsx 는 전체로 믿기 쉬운 깨진 파일이다.
     */
    public static final int MAX_FILE_BYTES = 20 * 1024 * 1024;

    /** 파일 이름 — {@code resources/read} 의 내용에는 이름 칸이 없어 {@code _meta} 에 싣는다(잘린 파일의 표시가 이름에 있다). */
    public static final String META_FILE_NAME = "com.daquv.quvi/fileName";

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final String STAGE_READ = "stage=read";
    // 무엇을 읽으려 했는지 모르는 읽기(남의 주소·만료·위조)의 줄 — 도구 이름이 주소 안에 있어 열지 못하면 모른다.
    private static final String ACTION_UNOPENED = "resource.read";

    private final Map<String, McpExportTools.FileSource> tools = new LinkedHashMap<>();
    private final McpStatelessHandles handles;
    private final ToolCallGate surfaceGate;
    private final AuditLogService auditLogService;

    public McpExportFiles(List<McpExportTools.FileSource> fileTools, McpStatelessHandles handles,
                          ToolPolicyService toolPolicyService, AuditLogService auditLogService) {
        fileTools.forEach(tool -> tools.put(tool.name(), tool));
        this.handles = handles;
        this.surfaceGate = toolPolicyService.forSurface(McpSurface.DATA.getServerName());
        this.auditLogService = auditLogService;
    }

    public static boolean serves(String uri) {
        return uri != null && uri.startsWith(SCHEME);
    }

    /** @param uri {@link #serves} 가 참인 주소 */
    public McpSkillsResponder.Answer read(String userId, String uri) {
        ObjectNode link;
        try {
            link = handles.open(uri.substring(SCHEME.length()), McpStatelessHandles.KIND_FILE, McpSurface.DATA, userId);
        } catch (McpStatelessHandles.InvalidHandle e) {
            auditLogService.recordAs(userId, ACTION_UNOPENED, McpSurface.DATA.getServerName(), false, e.getMessage(),
                    null);
            return notFound(uri);
        }
        String name = link.path(McpExportTools.KEY_TOOL).asText();
        McpExportTools.FileSource tool = tools.get(name);
        String summary = STAGE_READ + " format=" + link.path(McpExportTools.KEY_FORMAT).asText();
        if (tool == null) {
            auditLogService.recordAs(userId, ACTION_UNOPENED, McpSurface.DATA.getServerName(), false,
                    "tool '" + name + "' is not available", null);
            return notFound(uri);
        }
        // 주소를 낸 뒤 숨기거나 막은 도구의 파일은 내주지 않는다 — 읽기가 곧 데이터가 나가는 때다.
        ToolCallGate.Decision decision = surfaceGate.check(userId, name);
        if (!decision.allowed()) {
            record(userId, name, false, decision.reason(), summary);
            return refused(decision.message());
        }
        if (!tool.openTo(userId)) {
            record(userId, name, false, "not open to this person", summary);
            return refused("tool '" + name + "' is not available");
        }
        byte[] bytes;
        McpExportTools.Produced file;
        try {
            file = tool.produce(userId, link);
            bytes = drain(file);
        } catch (TooLarge e) {
            record(userId, name, false, "file over " + MAX_FILE_BYTES + " bytes", summary);
            return refused("This file is larger than " + (MAX_FILE_BYTES / (1024 * 1024)) + " MB, the most one read hands "
                    + "out. Narrow it — filter the rows or pick fewer columns — and export again.");
        } catch (RuntimeException e) {
            if (!McpToolSupport.isRefusal(e)) {
                log.warn("MCP resources/read {} 실패 (userId={}): {}", name, userId, e.toString(), e);
            }
            String refusal = McpToolSupport.errorText(e);
            record(userId, name, false, refusal, summary);
            return refused(refusal);
        }
        record(userId, name, true, null, summary + " bytes=" + bytes.length);
        ObjectNode result = MAPPER.createObjectNode();
        ObjectNode content = result.putArray("contents").addObject();
        content.put("uri", uri);
        content.put("mimeType", file.mimeType());
        content.put("blob", Base64.getEncoder().encodeToString(bytes));
        content.putObject("_meta").put(META_FILE_NAME, file.fileName());
        return McpSkillsResponder.Answer.ok(result);
    }

    // 파일이 상한을 넘으면 거기서 멈춘다 — 만든 쪽의 body 는 실패에 임시 파일을 지운다.
    private static byte[] drain(McpExportTools.Produced file) {
        Capped out = new Capped();
        try {
            file.body().writeTo(out);
        } catch (IOException e) {
            throw causedByCap(e) ? new TooLarge() : new IllegalStateException(e);
        } catch (RuntimeException e) {
            if (causedByCap(e)) {
                throw new TooLarge();
            }
            throw e;
        }
        return out.toByteArray();
    }

    private static boolean causedByCap(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof OverCap) {
                return true;
            }
        }
        return false;
    }

    private void record(String userId, String tool, boolean allowed, String reason, String summary) {
        auditLogService.recordAs(userId, "tool." + tool, McpSurface.DATA.getServerName(), allowed, reason, summary);
    }

    private static McpSkillsResponder.Answer notFound(String uri) {
        return McpSkillsResponder.Answer.error(McpServer.ERR_RESOURCE_NOT_FOUND, "Resource not found: " + uri);
    }

    private static McpSkillsResponder.Answer refused(String message) {
        return McpSkillsResponder.Answer.error(McpServer.ERR_INTERNAL, message);
    }

    private static final class OverCap extends IOException {
        OverCap() {
            super("over the file cap");
        }
    }

    private static final class TooLarge extends RuntimeException {
    }

    private static final class Capped extends ByteArrayOutputStream {

        @Override
        public synchronized void write(int b) {
            ensure(1);
            super.write(b);
        }

        @Override
        public synchronized void write(byte[] b, int off, int len) {
            ensure(len);
            super.write(b, off, len);
        }

        private void ensure(int more) {
            if (count + (long) more > MAX_FILE_BYTES) {
                throw new UncheckedOverCap();
            }
        }
    }

    // ByteArrayOutputStream 의 write 는 IOException 을 던지지 못한다 — 원인에 OverCap 을 실어 넘긴다.
    private static final class UncheckedOverCap extends RuntimeException {
        UncheckedOverCap() {
            super(new OverCap());
        }
    }
}
