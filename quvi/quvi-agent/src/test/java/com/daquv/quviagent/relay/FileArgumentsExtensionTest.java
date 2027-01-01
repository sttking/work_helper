package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class FileArgumentsExtensionTest {

    private final ToolFiles files = new ToolFiles() {
        @Override
        public Placed place(String name, byte[] bytes) {
            throw new UnsupportedOperationException();
        }

        @Override
        public byte[] read(String name) {
            return ("content:" + name).getBytes(StandardCharsets.UTF_8);
        }
    };

    @Test
    void resolvesBase64ThroughLocalRefAndOneOf() {
        Map<String, Object> schema = Map.of(
                "$defs", Map.of(
                        "FileBlob", Map.of("type", "string", "contentEncoding", "base64")
                ),
                "type", "object",
                "properties", Map.of(
                        "attachment", Map.of("$ref", "#/$defs/FileBlob"),
                        "payload", Map.of("oneOf", List.of(
                                Map.of("type", "integer"),
                                Map.of("type", "string", "contentEncoding", "base64")
                        ))
                )
        );
        Map<String, Object> args = Map.of(
                "attachment", "workspace:report.pdf",
                "payload", "workspace:data.csv"
        );

        Map<String, Object> resolved = FileArguments.resolve(schema, args, files);
        assertThat(resolved.get("attachment"))
                .isEqualTo(Base64.getEncoder().encodeToString("content:report.pdf".getBytes(StandardCharsets.UTF_8)));
        assertThat(resolved.get("payload"))
                .isEqualTo(Base64.getEncoder().encodeToString("content:data.csv".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void refusesMoreThanMaxFilesPerCall() {
        Map<String, Object> schema = Map.of(
                "type", "object",
                "properties", Map.of(
                        "files", Map.of(
                                "type", "array",
                                "items", Map.of("type", "string", "contentEncoding", "base64")
                        )
                )
        );
        List<String> tooMany = new ArrayList<>();
        for (int i = 0; i < FileArguments.MAX_FILES_PER_CALL + 1; i++) {
            tooMany.add("workspace:f" + i + ".txt");
        }
        Map<String, Object> args = Map.of("files", tooMany);

        assertThatThrownBy(() -> FileArguments.resolve(schema, args, files))
                .isInstanceOf(FileArguments.Refused.class)
                .hasMessageContaining("20");
    }
}
