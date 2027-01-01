package com.daquv.quviagent.llm.util;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import lombok.extern.slf4j.Slf4j;
import com.fasterxml.jackson.core.type.TypeReference;
import com.daquv.quviagent.llm.common.LlmResponseParseException;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;

import static com.daquv.quviagent.llm.common.LlmBodyLog.bodyLength;

/**
 * LLM 이 뱉은 "JSON 비슷한 것"을 억지로 파싱한다 — 코드펜스·Python 리터럴·홑따옴표·후행 쉼표·
 * 안 닫힌 괄호를 차례로 손봐서 통과시킨다. <b>수리는 best-effort 이고 오탐이 있다</b>(예:
 * 문자열 안의 {@code None} 도 {@code null} 로 바뀐다). 스키마가 보장되는 경로에는 쓰지 말 것.
 */
@Slf4j
public class LlmJsonResponseParser {

    private final ObjectMapper objectMapper = JsonMappers.DEFAULT;

    /**
     * 코드펜스·머리말 같은 JSON 밖 잡음을 먼저 걷어낸 뒤 파싱한다.
     *
     * @throws LlmResponseParseException 파싱 실패 — <b>null 을 돌려주지 않는다</b>.
     */
    public Map<String, Object> parseResponse(String response) {
        try {
            String cleaned = preprocessLLMResponse(response);

            if (isValidJson(cleaned)) {
                return parseJson(cleaned);
            }

            String repaired = repairJsonStructure(cleaned);
            log.info("수리된 JSON - length: {}", bodyLength(repaired));

            return parseJson(repaired);

        } catch (Exception e) {
            throw new LlmResponseParseException(
                    "Failed to parse response - length: " + bodyLength(response), "json", e);
        }
    }

    /** JSON 문법과 무관한, LLM 이라서 생기는 오염만 걷어낸다. */
    private String preprocessLLMResponse(String response) {
        String cleaned = response.trim();

        cleaned = removeCodeBlocks(cleaned);

        // ⚠️ 문자열 내부까지 무차별 치환한다 — 값에 "None" 이 들어 있으면 같이 바뀐다.
        cleaned = cleaned.replace("None", "null")
                .replace("True", "true")
                .replace("False", "false");

        cleaned = convertSingleQuotesToDouble(cleaned);

        return cleaned;
    }

    /** ⚠️ 아래 호출 순서가 계약이다 — 특히 이스케이프가 괄호 균형보다 먼저 와야 한다. */
    private String repairJsonStructure(String json) {
        String repaired = json;

        repaired = extractValidJson(repaired);

        repaired = escapeNewlinesInStrings(repaired);

        repaired = balanceBraces(repaired);

        // 배열이 아닌 경우에만 바깥 중괄호를 씌운다.
        if (!repaired.startsWith("{") && !repaired.startsWith("[")) {
            repaired = "{" + repaired;
        }
        if (!repaired.endsWith("}") && !repaired.endsWith("]")) {
            repaired = repaired + "}";
        }

        repaired = normalizeBraces(repaired);

        repaired = removeTrailingCommas(repaired);

        if (isValidJson(repaired)) {
            return repaired;
        }

        // 그래도 안 되면 가장 큰 완전한 객체 하나만 건져 본다.
        String extracted = extractLargestJsonObject(repaired);
        if (extracted != null) {
            return extracted;
        }

        return repaired;
    }


    private Map<String, Object> parseJson(String json) throws Exception {
        try {
            TypeReference<Map<String, Object>> typeRef = new TypeReference<Map<String, Object>>() {
            };
            Map<String, Object> result = objectMapper.readValue(json, typeRef);
            log.debug("JSON 객체 파싱 성공 - keys: {}", result.keySet());
            return result;

        } catch (MismatchedInputException e) {
            // 최상위가 배열이면 Jackson 이 여기로 떨어뜨린다 — 메시지 문자열 말고는 구분할 단서가 없다.
            String errorMsg = e.getMessage();
            if (errorMsg != null && (errorMsg.contains("from Array value") || errorMsg.contains("START_ARRAY"))) {
                log.debug("배열 응답 감지 - 배열 파싱 시도");
                return parseJsonArray(json);
            }
            throw e;
        }
    }

    /**
     * 배열 전체를 {@code "items"} 로 감싸되, <b>첫 요소의 키를 최상위에도 복사</b>한다 — 배열
     * 응답을 단일 객체처럼 읽던 호출부를 위한 하위호환이라, 최상위 키가 첫 요소에서만 온다.
     */
    private Map<String, Object> parseJsonArray(String json) throws Exception {
        TypeReference<List<Object>> arrayTypeRef = new TypeReference<List<Object>>() {
        };
        List<Object> list = objectMapper.readValue(json, arrayTypeRef);

        log.debug("배열 파싱 완료 - 요소 개수: {}", list.size());

        Map<String, Object> result = new LinkedHashMap<>();

        result.put("items", list);

        if (!list.isEmpty() && list.get(0) instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> firstItem = (Map<String, Object>) list.get(0);

            for (Map.Entry<String, Object> entry : firstItem.entrySet()) {
                // "items" 키는 배열 자체가 이미 차지했으므로 덮지 않는다.
                if (!"items".equals(entry.getKey())) {
                    result.put(entry.getKey(), entry.getValue());
                }
            }

            log.debug("배열의 첫 번째 요소를 최상위 키로 복사 완료");
        }

        log.debug("배열을 Map으로 변환 완료 - keys: {}", result.keySet());
        return result;
    }


    private boolean isValidJson(String json) {
        if (json == null || json.isBlank()) {
            return false;
        }

        String trimmed = json.trim();

        try {
            objectMapper.readTree(trimmed);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** ⚠️ 문자열 리터럴 안의 괄호도 함께 센다 — 값에 중괄호가 있으면 잘못 세어 붙인다. */
    private String balanceBraces(String json) {
        int openBraces = 0;
        int openBrackets = 0;

        for (char c : json.toCharArray()) {
            if (c == '{')
                openBraces++;
            else if (c == '}')
                openBraces--;
            else if (c == '[')
                openBrackets++;
            else if (c == ']')
                openBrackets--;
        }

        StringBuilder result = new StringBuilder(json);
        for (int i = 0; i < openBraces; i++) {
            result.append('}');
        }
        for (int i = 0; i < openBrackets; i++) {
            result.append(']');
        }

        return result.toString();
    }

    private String removeCodeBlocks(String input) {
        String[] patterns = {
                "```json\\s*",
                "```\\s*",
                "`{3,}.*?`{3,}",
                "^```.*\n",
                "\n```.*$"
        };

        String result = input;
        for (String pattern : patterns) {
            result = result.replaceAll(pattern, "");
        }

        return result.trim();
    }

    /**
     * JSON 추출 로직
     */
    private String extractValidJson(String input) {
        String trimmed = input.trim();

        if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
            return trimmed;
        }
        if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
            return trimmed;
        }

        String extracted = extractJsonFromText(trimmed);
        if (extracted != null) {
            return extracted;
        }

        log.warn("입력에서 JSON을 추출할 수 없음, 원본 반환 - length: {}", bodyLength(trimmed));
        return trimmed;
    }

    /**
     * 텍스트에서 JSON 부분을 추출 (이중 중괄호 패턴 포함)
     */
    private String extractJsonFromText(String input) {
        int doubleBraceStart = input.indexOf("{{");
        if (doubleBraceStart != -1) {
            log.debug("이중 중괄호 패턴 발견, 위치: {}", doubleBraceStart);
            return extractBalancedJson(input, doubleBraceStart, "{{", "}}");
        }

        int singleBraceStart = input.indexOf("{");
        if (singleBraceStart != -1) {
            log.debug("일반 중괄호 패턴 발견, 위치: {}", singleBraceStart);
            return extractBalancedJson(input, singleBraceStart, "{", "}");
        }

        int arrayStart = input.indexOf("[");
        if (arrayStart != -1) {
            log.debug("배열 패턴 발견, 위치: {}", arrayStart);
            return extractBalancedJson(input, arrayStart, "[", "]");
        }

        return null;
    }

    /**
     * 균형잡힌 브레이스/브래킷으로 JSON 추출
     */
    private String extractBalancedJson(String input, int startPos, String openToken,
                                       String closeToken) {
        int openCount = 0;
        int currentPos = startPos;

        while (currentPos < input.length()) {
            if (input.startsWith(openToken, currentPos)) {
                openCount++;
                currentPos += openToken.length();
            } else if (input.startsWith(closeToken, currentPos)) {
                openCount--;
                currentPos += closeToken.length();

                if (openCount == 0) {
                    String extracted = input.substring(startPos, currentPos);
                    log.debug("균형잡힌 JSON 추출 - length: {}", bodyLength(extracted));
                    return extracted;
                }
            } else {
                currentPos++;
            }
        }

        log.warn("닫는 토큰을 찾을 수 없음: {}", openToken);
        return null;
    }

    /**
     * 중첩된 구조를 포함한 가장 큰 JSON 객체 추출
     */
    private String extractLargestJsonObject(String input) {
        int firstBrace = input.indexOf('{');
        if (firstBrace == -1) {
            return null;
        }

        int braceCount = 0;
        int start = firstBrace;
        int end = -1;

        for (int i = firstBrace; i < input.length(); i++) {
            char c = input.charAt(i);

            if (c == '{') {
                braceCount++;
            } else if (c == '}') {
                braceCount--;
                if (braceCount == 0) {
                    end = i;
                    break;
                }
            }
        }

        if (end != -1) {
            String extracted = input.substring(start, end + 1);
            return extracted;
        }

        return null;
    }

    /**
     * 중첩 중괄호를 하나로 정규화
     */
    private String normalizeBraces(String input) {
        String result = input;
        while (result.contains("{{") && result.contains("}}")) {
            result = result.replace("{{", "{").replace("}}", "}");
        }
        return result;
    }

    private String convertSingleQuotesToDouble(String input) {
        StringBuilder result = new StringBuilder();
        boolean inString = false;
        boolean inDoubleQuote = false;
        boolean escaped = false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);

            if (escaped) {
                result.append(c);
                escaped = false;
                continue;
            }

            if (c == '\\') {
                result.append(c);
                escaped = true;
                continue;
            }

            if (c == '"' && !inString) {
                inDoubleQuote = !inDoubleQuote;
                result.append(c);
            } else if (c == '\'' && !inDoubleQuote) {
                if (inString) {
                    result.append('"');
                    inString = false;
                } else {
                    if (isStringStart(input, i)) {
                        result.append('"');
                        inString = true;
                    } else {
                        result.append(c);
                    }
                }
            } else {
                result.append(c);
            }
        }

        return result.toString();
    }

    private boolean isStringStart(String input, int index) {
        boolean validPrefix = false;
        for (int i = index - 1; i >= 0; i--) {
            char c = input.charAt(i);
            if (Character.isWhitespace(c))
                continue;
            if (c == ':' || c == '[' || c == ',' || c == '{') {
                validPrefix = true;
            }
            break;
        }

        if (!validPrefix)
            return false;

        boolean foundClosing = false;
        for (int i = index + 1; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c == '\'') {
                foundClosing = true;
                break;
            }
            if (c == '{' || c == '}' || c == '[' || c == ']') {
                break;
            }
        }

        return foundClosing;
    }

    /**
     * JSON에서 후행 쉼표를 제거하는 메서드
     */
    private String removeTrailingCommas(String input) {
        String result = input;

        // 중첩 구조는 한 번에 안 걷히므로 고정점까지 돌린다.
        String previousResult;
        do {
            previousResult = result;
            result = result.replaceAll(",\\s*]", "]");
            result = result.replaceAll(",\\s*}", "}");
        } while (!result.equals(previousResult));

        log.debug("후행 쉼표 제거 완료 - length: {} → {}", bodyLength(input), bodyLength(result));
        return result;
    }

    /**
     * JSON 문자열 내부의 줄바꿈 문자를 이스케이프하는 메서드
     * 큰따옴표로 둘러싸인 문자열 내부의 줄바꿈(\n, \r, \r\n)을 \n으로 이스케이프
     */
    private String escapeNewlinesInStrings(String input) {
        StringBuilder result = new StringBuilder();
        boolean inString = false;
        boolean escaped = false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);

            if (escaped) {
                result.append(c);
                escaped = false;
                continue;
            }

            if (c == '\\') {
                result.append(c);
                escaped = true;
                continue;
            }

            if (c == '"') {
                inString = !inString;
                result.append(c);
                continue;
            }

            if (inString) {
                if (c == '\n') {
                    result.append("\\n");
                } else if (c == '\r') {
                    if (i + 1 < input.length() && input.charAt(i + 1) == '\n') {
                        result.append("\\n");
                        i++; // 다음 문자 건너뛰기
                    } else {
                        result.append("\\n");
                    }
                } else if (c == '\t') {
                    result.append("\\t");
                } else {
                    result.append(c);
                }
            } else {
                result.append(c);
            }
        }

        return result.toString();
    }
}