package com.daquv.quviagent.relay;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 도구 인자 속 작업 공간 파일의 참조 — 서버가 입력 schema 에 {@code contentEncoding: base64} 로 밝힌 글 칸에 모델이
 * {@value #PREFIX}{@code <경로>} 를 쓰면, 게이트가 서버로 보내기 직전에 그 파일의 내용(base64)으로 바꾼다. 도구 이름도 서버 주소도
 * 보지 않고 schema 의 표시만 본다.
 *
 * <p>함정: 다른 칸의 {@value #PREFIX} 글은 모델이 쓴 글이라 건드리지 않는다. {@code oneOf}·{@code $ref} 로 갈라진 schema 는 따라가지
 * 않는다 — 그 칸은 참조가 아니라 글로 간다.
 */
final class FileArguments {

    static final String PREFIX = "workspace:";
    static final int MAX_FILES_PER_CALL = 20;
    private static final String BASE64 = "base64";
    private static final int MAX_REF_DEPTH = 16;
    private static final List<String> NAME_KEYS = List.of("filename", "file_name", "fileName", "name");

    private FileArguments() {
    }

    /**
     * 서버로 나가는 파일 하나.
     *
     * @param place   인자 안의 자리({@code attachments[0].content})
     * @param name    같은 객체에 적힌 파일 이름 — 받는 쪽이 보는 이름이다. 없으면 null
     * @param path    작업 공간의 경로. 모델이 내용을 바로 적었으면 null
     * @param content 나가는 글(base64)
     */
    record Sent(String place, String name, String path, String content) {

        /** 카드의 한 줄. 이름은 부르는 쪽이 지은 글이라 따옴표로 가둔다 — quring 이 잰 크기인 척하지 못한다. */
        String line() {
            StringBuilder out = new StringBuilder("File ").append(quoted(name != null ? name : path != null ? path : place));
            if (path != null && name != null) {
                out.append(" from ").append(quoted(path));
            }
            byte[] bytes;
            try {
                bytes = Base64.getDecoder().decode(content.replaceAll("\\s", ""));
            } catch (IllegalArgumentException e) {
                return out.append(": its content is not base64, so its size is not known").toString();
            }
            return out.append(": ").append(String.format(Locale.ROOT, "%,d", bytes.length)).append(" bytes, sha256 ")
                    .append(sha256(bytes)).toString();
        }

        private static String quoted(String text) {
            return '"' + CallLines.visible(text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")) + '"';
        }

        private static String sha256(byte[] bytes) {
            try {
                return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** 참조를 풀 수 없다 — 메시지가 그대로 모델에게 간다. 내용은 싣지 않는다. */
    static final class Refused extends RuntimeException {
        Refused(String message) {
            super(message);
        }
    }

    /**
     * @return 참조를 내용으로 바꾼 인자. 참조가 없으면 받은 것 그대로
     * @param files 이 턴이 작업 공간을 가지지 않았으면 null — 참조가 있으면 거절한다
     * @throws Refused 파일이 없거나 상한을 넘었거나 이 턴에 작업 공간이 없을 때
     */
    static Map<String, Object> resolve(Map<String, Object> schema, Map<String, Object> arguments, ToolFiles files) {
        return resolve(schema, arguments, files, new LinkedHashMap<>());
    }

    /** @param sent 나가는 파일이 자리마다 하나씩 담긴다 — 모델이 내용을 바로 적은 칸도 든다 */
    static Map<String, Object> resolve(Map<String, Object> schema, Map<String, Object> arguments, ToolFiles files,
                                       Map<String, Sent> sent) {
        Object out = new Walk(schema, files, sent, true).walk(schema, arguments, "", null, 0);
        @SuppressWarnings("unchecked")
        Map<String, Object> resolved = (Map<String, Object>) out;
        return resolved;
    }

    /** 참조를 풀지 않는 길로 나가는 인자의 파일 — 참조처럼 적힌 글도 적힌 그대로의 내용으로 친다. */
    static List<Sent> written(Map<String, Object> schema, Map<String, Object> arguments) {
        Map<String, Sent> sent = new LinkedHashMap<>();
        new Walk(schema, null, sent, false).walk(schema, arguments, "", null, 0);
        return List.copyOf(sent.values());
    }

    /** 이 칸에 참조를 쓸 수 있다고 모델이 알도록 입력 schema 의 해당 칸 설명에 한 줄을 더한 사본. 그런 칸이 없으면 받은 것 그대로. */
    static Map<String, Object> describe(Map<String, Object> schema) {
        Object out = annotate(schema);
        @SuppressWarnings("unchecked")
        Map<String, Object> described = (Map<String, Object>) out;
        return described;
    }

    private static boolean takesBytes(Map<?, ?> schema) {
        return BASE64.equals(schema.get("contentEncoding"));
    }

    private static final class Walk {
        private final Map<String, Object> root;
        private final ToolFiles files;
        private final Map<String, Sent> sent;
        private final boolean resolves;
        private int references;

        Walk(Map<String, Object> root, ToolFiles files, Map<String, Sent> sent, boolean resolves) {
            this.root = root;
            this.files = files;
            this.sent = sent;
            this.resolves = resolves;
        }

        Object walk(Object schema, Object value, String place, String name, int depth) {
            if (!(schema instanceof Map<?, ?> s) || depth > MAX_REF_DEPTH) {
                return value;
            }
            if (s.get("$ref") instanceof String ref) {
                Object target = resolveLocalRef(root, ref);
                if (target != null) {
                    return walk(target, value, place, name, depth + 1);
                }
            }
            if (takesBytes(s)) {
                return value instanceof String text ? bytes(text, place, name) : value;
            }
            Object current = value;
            for (String combiner : List.of("oneOf", "anyOf", "allOf")) {
                if (s.get(combiner) instanceof List<?> branches) {
                    for (Object branch : branches) {
                        Object after = walk(branch, current, place, name, depth + 1);
                        if (after != current) {
                            current = after;
                            if (!"allOf".equals(combiner)) {
                                return current;
                            }
                        }
                    }
                }
            }
            if (current instanceof Map<?, ?> object && s.get("properties") instanceof Map<?, ?> properties) {
                String named = nameIn(object);
                Map<String, Object> copy = null;
                for (Map.Entry<?, ?> property : properties.entrySet()) {
                    String key = String.valueOf(property.getKey());
                    if (!object.containsKey(key)) {
                        continue;
                    }
                    Object before = object.get(key);
                    Object after = walk(property.getValue(), before, place.isEmpty() ? key : place + "." + key, named,
                            depth + 1);
                    if (after != before) {
                        copy = copy == null ? copyOf(object) : copy;
                        copy.put(key, after);
                    }
                }
                return copy == null ? current : copy;
            }
            if (current instanceof List<?> list && s.get("items") instanceof Map<?, ?> items) {
                List<Object> copy = null;
                for (int i = 0; i < list.size(); i++) {
                    Object after = walk(items, list.get(i), place + "[" + i + "]", null, depth + 1);
                    if (after != list.get(i)) {
                        copy = copy == null ? new ArrayList<>(list) : copy;
                        copy.set(i, after);
                    }
                }
                return copy == null ? current : copy;
            }
            return current;
        }

        private String bytes(String text, String place, String name) {
            if (!resolves || !text.startsWith(PREFIX)) {
                // allOf 의 앞 갈래가 이미 내용으로 바꾼 칸이면 그 파일로 남는다.
                sent.putIfAbsent(place, new Sent(place, name, null, text));
                return text;
            }
            if (++references > MAX_FILES_PER_CALL) {
                throw new Refused("At most " + MAX_FILES_PER_CALL + " workspace files may be passed in one tool call.");
            }
            String path = text.substring(PREFIX.length());
            String content = content(path, files);
            sent.put(place, new Sent(place, name, path.strip(), content));
            return content;
        }

        private static String nameIn(Map<?, ?> object) {
            for (String key : NAME_KEYS) {
                if (object.get(key) instanceof String name && !name.isBlank()) {
                    return name;
                }
            }
            return null;
        }
    }

    private static Object resolveLocalRef(Map<String, Object> root, String ref) {
        if (root == null || ref == null || !ref.startsWith("#/")) {
            return null;
        }
        Object node = root;
        for (String segment : ref.substring(2).split("/")) {
            String key = segment.replace("~1", "/").replace("~0", "~");
            if (node instanceof Map<?, ?> map && map.containsKey(key)) {
                node = map.get(key);
            } else {
                return null;
            }
        }
        return node;
    }

    private static String content(String path, ToolFiles files) {
        String name = path.strip();
        if (name.isEmpty()) {
            throw new Refused("A workspace file reference needs a path: " + PREFIX + "<path>.");
        }
        if (files == null) {
            throw new Refused("This turn has no workspace of its own, so a workspace file cannot be sent to a tool.");
        }
        try {
            return Base64.getEncoder().encodeToString(files.read(name));
        } catch (NoSuchFileException e) {
            throw new Refused("No such workspace file: " + name + ". Nothing was sent.");
        } catch (IllegalArgumentException e) {
            throw new Refused(e.getMessage() + ". Nothing was sent.");
        } catch (IOException e) {
            throw new Refused("The workspace file could not be read: " + name + ". Nothing was sent.");
        }
    }

    private static Map<String, Object> copyOf(Map<?, ?> source) {
        Map<String, Object> copy = new LinkedHashMap<>();
        source.forEach((k, v) -> copy.put(String.valueOf(k), v));
        return copy;
    }

    private static Object annotate(Object schema) {
        if (!(schema instanceof Map<?, ?> s)) {
            return schema;
        }
        if (takesBytes(s)) {
            Map<String, Object> copy = copyOf(s);
            String hint = "To send a workspace file, write " + PREFIX + "<path> here instead of its content.";
            Object text = s.get("description");
            copy.put("description", text instanceof String d && !d.isBlank() ? d + " " + hint : hint);
            return copy;
        }
        Map<String, Object> copy = null;
        if (s.get("properties") instanceof Map<?, ?> properties) {
            Map<String, Object> described = new LinkedHashMap<>();
            boolean changed = false;
            for (Map.Entry<?, ?> property : properties.entrySet()) {
                Object after = annotate(property.getValue());
                changed |= after != property.getValue();
                described.put(String.valueOf(property.getKey()), after);
            }
            if (changed) {
                copy = copyOf(s);
                copy.put("properties", described);
            }
        }
        if (s.get("items") instanceof Map<?, ?> items) {
            Object after = annotate(items);
            if (after != items) {
                copy = copy == null ? copyOf(s) : copy;
                copy.put("items", after);
            }
        }
        return copy == null ? schema : copy;
    }
}
