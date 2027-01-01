package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.NoSuchFileException;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * invariant — a workspace:<path> reference becomes the file's bytes only where the tool's input schema declares a base64
 * string, at any depth of an object or a list; a workspace: text anywhere else is the model's own text and is sent as it
 * is. Where the schema declares such a place, the model is told in its description that a reference may be written there.
 *
 * Rule: SBX-I16
 */
class FileArgumentsTest {

    private static final byte[] BYTES = "abc".getBytes(StandardCharsets.UTF_8);
    private static final String ENCODED = Base64.getEncoder().encodeToString(BYTES);

    private static final ToolFiles FILES = new ToolFiles() {
        @Override
        public Placed place(String name, byte[] bytes) {
            throw new UnsupportedOperationException();
        }

        @Override
        public byte[] read(String name) throws java.io.IOException {
            if (!name.equals("a.bin")) {
                throw new NoSuchFileException(name);
            }
            return BYTES;
        }
    };

    private static final Map<String, Object> BINARY = Map.of("type", "string", "contentEncoding", "base64");
    private static final Map<String, Object> SCHEMA = Map.of("type", "object", "properties", Map.of(
            "note", Map.of("type", "string"),
            "file", BINARY,
            "docs", Map.of("type", "array", "items", Map.of("type", "object", "properties", Map.of("body", BINARY)))));

    @Test
    void aReferenceIsSwappedOnlyWhereTheSchemaDeclaresBase64() {
        Map<String, Object> args = Map.of("note", "workspace:a.bin", "file", "workspace:a.bin", "docs",
                List.of(Map.of("body", "workspace:a.bin"), Map.of("body", "already-encoded")));

        Map<String, Object> sent = FileArguments.resolve(SCHEMA, args, FILES);

        assertThat(sent.get("note")).isEqualTo("workspace:a.bin");
        assertThat(sent.get("file")).isEqualTo(ENCODED);
        assertThat(sent.get("docs")).isEqualTo(List.of(Map.of("body", ENCODED), Map.of("body", "already-encoded")));
        assertThat(args.get("file")).isEqualTo("workspace:a.bin");
    }

    @Test
    void argumentsWithoutAReferenceComeBackAsTheSameObject() {
        Map<String, Object> args = Map.of("note", "hello", "file", "QUJD");

        assertThat(FileArguments.resolve(SCHEMA, args, null)).isSameAs(args);
    }

    @Test
    void aReferenceIsRefusedWhenThereIsNoWorkspaceOrNoSuchFile() {
        assertThatThrownBy(() -> FileArguments.resolve(SCHEMA, Map.of("file", "workspace:a.bin"), null))
                .isInstanceOf(FileArguments.Refused.class).hasMessageContaining("no workspace");
        assertThatThrownBy(() -> FileArguments.resolve(SCHEMA, Map.of("file", "workspace:b.bin"), FILES))
                .isInstanceOf(FileArguments.Refused.class).hasMessageContaining("No such workspace file: b.bin");
        assertThatThrownBy(() -> FileArguments.resolve(SCHEMA, Map.of("file", "workspace:"), FILES))
                .isInstanceOf(FileArguments.Refused.class).hasMessageContaining("needs a path");
    }

    @Test
    void theModelIsToldWhereAReferenceMayBeWritten() {
        Map<String, Object> described = FileArguments.describe(SCHEMA);

        String description = String.valueOf(((Map<?, ?>) ((Map<?, ?>) described.get("properties")).get("file"))
                .get("description"));
        assertThat(description).contains("workspace:<path>");
        assertThat(((Map<?, ?>) ((Map<?, ?>) described.get("properties")).get("note")).get("description")).isNull();
        Map<String, Object> plain = Map.of("type", "object", "properties", Map.of("q", Map.of("type", "string")));
        assertThat(FileArguments.describe(plain)).isSameAs(plain);
    }
}
