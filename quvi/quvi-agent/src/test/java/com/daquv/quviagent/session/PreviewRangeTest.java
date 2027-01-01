package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.workspace.AttachmentCaps;
import com.daquv.quviagent.workspace.DocumentConverter;
import com.daquv.quviagent.workspace.FilePreviews;
import com.daquv.quviagent.workspace.fileextract.FileTextExtractor;

/**
 * boundary — the screen opens a large PDF by asking for parts of it, so the preview answers a Range with that part, the whole
 * length and the version the part belongs to.
 *
 * Rule: CNM-I27
 */
class PreviewRangeTest {

    @TempDir
    Path dir;

    @RestController
    static class Door {
        private final FilePreviews previews = new FilePreviews(new StaticListableBeanFactory().getBeanProvider(DocumentConverter.class),
                new FileTextExtractor(), AttachmentCaps.NONE, 1);
        private final Path file;

        Door(Path file) {
            this.file = file;
        }

        @GetMapping("/preview")
        ResponseEntity<?> preview() throws Exception {
            return PreviewResponses.of(previews, file);
        }
    }

    @Test
    void aPartOfAPdfIsAnsweredWithItsPlaceAndVersion() throws Exception {
        Path file = Files.write(dir.resolve("a.pdf"), "%PDF-1.7 0123456789".getBytes(StandardCharsets.UTF_8));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new Door(file)).build();

        MockHttpServletResponse part = mvc.perform(get("/preview").header("Range", "bytes=9-12")).andReturn().getResponse();

        assertThat(part.getStatus()).isEqualTo(206);
        assertThat(part.getContentAsString()).isEqualTo("0123");
        assertThat(part.getHeader("Content-Range")).isEqualTo("bytes 9-12/19");
        assertThat(part.getContentType()).isEqualTo("application/pdf");
        assertThat(part.getHeader("X-Quring-File-Version")).isNotBlank();
        assertThat(mvc.perform(get("/preview")).andReturn().getResponse().getContentAsByteArray()).hasSize(19);
    }
}
