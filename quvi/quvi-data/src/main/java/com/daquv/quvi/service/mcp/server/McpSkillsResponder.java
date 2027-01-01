package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Optional;

/**
 * Skills 확장(SEP-2640)의 method 다섯을 받은 skill 로 답한다 — 두 revision 이 같은 wire 를 낸다. 누구의 어느 skill 인지는
 * 호출자가 정하고({@link McpCustomContext#resolve}), 여기는 envelope 없는 {@code result} 나 오류만 만든다.
 */
public final class McpSkillsResponder {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private static final String SKILL_MIME = "text/markdown";

    private McpSkillsResponder() {}

    /** 둘 중 하나만 있다 — Skills 확장의 오류는 언제나 {@code -32602}(확장 규약)이다. */
    public record Answer(JsonNode result, int errorCode, String errorMessage) {

        static Answer ok(JsonNode result) {
            return new Answer(result, 0, null);
        }

        static Answer invalidParams(String message) {
            return new Answer(null, McpServer.ERR_INVALID_PARAMS, message);
        }

        static Answer error(int code, String message) {
            return new Answer(null, code, message);
        }
    }

    public static boolean isSkillMethod(String method) {
        return "skills/list".equals(method) || "skills/get".equals(method)
                || "resources/list".equals(method) || "resources/read".equals(method)
                || "resources/templates/list".equals(method);
    }

    /**
     * @param method {@link #isSkillMethod} 가 참인 것 — 그 밖은 {@link IllegalArgumentException}
     * @param params 요청의 {@code params} — 없으면 missing node
     */
    public static Answer respond(McpSurface surface, String method, JsonNode params,
                                 List<McpCustomContext.SkillFile> files) {
        ObjectNode result = MAPPER.createObjectNode();
        switch (method) {
            case "skills/list": {
                ArrayNode skills = result.putArray("skills");
                files.forEach(f -> skills.add(skillEntry(f)));
                return Answer.ok(result);
            }
            case "skills/get": {
                String uri = params.path("uri").asText(null);
                for (McpCustomContext.SkillFile f : files) {
                    if (f.uri().equals(uri)) {
                        result.set("skill", skillEntry(f));
                        return Answer.ok(result);
                    }
                }
                return Answer.invalidParams("unknown skill: " + uri);
            }
            case "resources/list": {
                ArrayNode resources = result.putArray("resources");
                if (surface.servesData()) {
                    for (McpUiResources.Entry screen : McpUiResources.ALL) {
                        ObjectNode card = resources.addObject();
                        card.put("uri", screen.uri());
                        card.put("name", screen.name());
                        card.put("description", screen.description());
                        card.put("mimeType", McpUiResources.MIME);
                    }
                }
                for (McpCustomContext.SkillFile f : files) {
                    ObjectNode r = resources.addObject();
                    r.put("uri", f.uri());
                    r.put("name", f.name());
                    r.put("description", f.description());
                    r.put("mimeType", SKILL_MIME);
                    r.put("size", f.size());
                }
                return Answer.ok(result);
            }
            case "resources/templates/list":
                result.putArray("resourceTemplates");
                return Answer.ok(result);
            case "resources/read": {
                String uri = params.path("uri").asText(null);
                Optional<McpUiResources.Entry> screen = surface.servesData() ? McpUiResources.find(uri) : Optional.empty();
                if (screen.isPresent()) {
                    ObjectNode content = result.putArray("contents").addObject();
                    content.put("uri", uri);
                    content.put("mimeType", McpUiResources.MIME);
                    content.put("text", McpUiResources.body(screen.get()));
                    content.putObject("_meta").putObject("ui").put("prefersBorder", true);
                    return Answer.ok(result);
                }
                for (McpCustomContext.SkillFile f : files) {
                    if (f.uri().equals(uri)) {
                        ObjectNode content = result.putArray("contents").addObject();
                        content.put("uri", f.uri());
                        content.put("mimeType", SKILL_MIME);
                        content.put("text", f.content());
                        return Answer.ok(result);
                    }
                }
                return Answer.invalidParams("unknown resource: " + uri);
            }
            default:
                throw new IllegalArgumentException("not a Skills extension method: " + method);
        }
    }

    private static ObjectNode skillEntry(McpCustomContext.SkillFile f) {
        ObjectNode entry = MAPPER.createObjectNode();
        entry.put("uri", f.uri());
        ObjectNode frontmatter = entry.putObject("frontmatter");
        frontmatter.put("name", f.name());
        frontmatter.put("description", f.description());
        ObjectNode resource = entry.putArray("resources").addObject();
        resource.put("uri", f.uri());
        resource.put("digest", f.digest());
        resource.put("size", f.size());
        return entry;
    }
}
