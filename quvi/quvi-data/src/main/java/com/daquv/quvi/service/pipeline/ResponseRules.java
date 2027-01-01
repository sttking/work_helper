package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.ResponseRule;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.RulePage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 2xx 응답 본문의 결과 코드를 정의의 응답 규칙에 맞춘다 — 위에서 아래로 처음 맞는 줄(DP-I8). 본문은 JSON 이거나, 경로의 첫 마디가
 * 뿌리 요소 이름인 XML 이다. 읽을 수 없는 본문은 어느 규칙에도 맞지 않는다.
 */
final class ResponseRules {

    /** 맞은 규칙과 그 경로에서 읽은 값. */
    record Hit(ResponseRule rule, String value) {
    }

    private static final int VALUE_MAX = 100;

    private ResponseRules() {
    }

    static Hit match(List<ResponseRule> rules, String body, int page, ObjectMapper json) {
        if (rules == null || rules.isEmpty() || body == null) return null;
        JsonNode tree = null;
        Document xml = null;
        boolean parsed = false;
        for (ResponseRule rule : rules) {
            if (rule.page() == RulePage.FIRST && page != 1 || rule.page() == RulePage.LATER && page == 1) continue;
            if (!parsed) {
                parsed = true;
                tree = jsonOf(json, body);
                if (tree == null) xml = xmlOf(body);
            }
            String value = tree != null ? jsonValue(tree, rule.path()) : xml != null ? xmlValue(xml, rule.path()) : null;
            if (value != null && rule.valuesOrEmpty().contains(value)) return new Hit(rule, shorten(value));
        }
        return null;
    }

    private static JsonNode jsonOf(ObjectMapper json, String body) {
        try {
            return json.readTree(body);
        } catch (IOException e) {
            return null;
        }
    }

    private static String jsonValue(JsonNode root, String path) {
        JsonNode node = RecordTransformer.at(root, path);
        return node == null || !node.isValueNode() || node.isNull() ? null : node.asText();
    }

    // 외부 개체·DOCTYPE 은 받지 않는다 — 원천이 보낸 본문이 우리 쪽 파일이나 주소를 읽게 하지 않는다.
    private static Document xmlOf(String body) {
        if (!body.stripLeading().startsWith("<")) return null;
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setXIncludeAware(false);
            f.setExpandEntityReferences(false);
            return f.newDocumentBuilder().parse(new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return null;
        }
    }

    private static String xmlValue(Document doc, String path) {
        String[] parts = path.split("\\.");
        Element node = doc.getDocumentElement();
        if (node == null || !parts[0].equals(node.getTagName())) return null;
        for (int i = 1; i < parts.length; i++) {
            node = child(node, parts[i]);
            if (node == null) return null;
        }
        return child(node, null) != null ? null : node.getTextContent().trim();
    }

    // name 이 null 이면 아무 자식 요소.
    private static Element child(Element parent, String name) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && (name == null || name.equals(e.getTagName()))) return e;
        }
        return null;
    }

    private static String shorten(String value) {
        return value.length() > VALUE_MAX ? value.substring(0, VALUE_MAX) + "…" : value;
    }
}
