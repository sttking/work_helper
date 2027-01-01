package com.daquv.quviagent.runtime.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.WorkspaceExtracts;
import com.daquv.quviagent.workspace.fileextract.FileTextExtractor;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — a zip of many documents without text tells the model the reason of the first ones and how many there are,
 * never all of them: the list alone would overflow the model's window.
 *
 * Rule: SBX-I11
 */
class BashUnreadableFilesTest {

    @TempDir
    Path root;

    @Test
    void ofManyFilesWithoutTextTheFirstAreListedAndAllAreCounted() throws Exception {
        JsonNode many = firstCommandOver(BashTool.MAX_UNREADABLE + 5);
        assertThat(many.path("unreadable")).hasSize(BashTool.MAX_UNREADABLE);
        assertThat(many.path("unreadable").path(0).path("reason").asText()).isNotBlank();
        assertThat(many.path("unreadableTotal").asInt()).isEqualTo(BashTool.MAX_UNREADABLE + 5);

        JsonNode few = firstCommandOver(BashTool.MAX_UNREADABLE);
        assertThat(few.path("unreadable")).hasSize(BashTool.MAX_UNREADABLE);
        assertThat(few.has("unreadableTotal")).isFalse();
    }

    private JsonNode firstCommandOver(int scans) throws Exception {
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        try (PDDocument blank = new PDDocument()) {
            blank.addPage(new PDPage());
            blank.save(pdf);
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (int i = 0; i < scans; i++) {
                zip.putNextEntry(new ZipEntry("scan" + i + ".pdf"));
                zip.write(pdf.toByteArray());
                zip.closeEntry();
            }
        }
        SessionWorkspaceService files = SessionWorkspaceService.at(root.resolve("of" + scans), 1 << 20, 7);
        files.put("u1", "c1", "scans.zip", bytes.toByteArray());
        BashTool bash = new BashTool(files, new WorkspaceExtracts(new FileTextExtractor()), "u1", "c1", () -> 10_000);

        return new ObjectMapper().readTree(bash.execute(new WorkflowControl("w1", e -> { }), "t1", "Bash",
                Map.of("command", "ls"))).path("data");
    }
}
