package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.client.egress.EgressTarget;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ArchiveKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.FormatKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.HttpSource;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.KeyPlacement;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.RecordFormat;
import com.daquv.quvi.service.pipeline.RecordTransformer.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.net.ssl.SSLSession;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — an HTTP response in CSV or XML, or compressed as ZIP (one named file) or gz, is read into JSON records where it
 * is received: what is kept as raw and what mapping reads is that JSON text, so a replay needs no archive. A charset that
 * cannot read the bytes falls back to the named one, an archive that unpacks past the limit or holds several files with
 * none named fails, and an XML document's DTD and external entities are never read.
 * Rule: DP-I26
 */
class PipelineSourceFormatTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final RunVariables VARS = new RunVariables(LocalDate.of(2026, 12, 12), null);

    private static final String CORP_XML = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><result><status>000</status>"
            + "<list><corp_code>00126380</corp_code><corp_name>Acme</corp_name><stock_code>005930</stock_code></list>"
            + "<list><corp_code>00000001</corp_code><corp_name>Other</corp_name><stock_code> </stock_code></list></result>";

    private static RecordFormat format(FormatKind kind, String delimiter, Boolean header, String charset, String fallback,
                                       ArchiveKind archive, String entry) {
        return new RecordFormat(kind, delimiter, header, charset, fallback, archive, entry);
    }

    private static byte[] zip(String... namesAndBodies) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (int i = 0; i < namesAndBodies.length; i += 2) {
                zip.putNextEntry(new ZipEntry(namesAndBodies[i]));
                zip.write(namesAndBodies[i + 1].getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private static byte[] gzip(String body) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write(body.getBytes(StandardCharsets.UTF_8));
        }
        return out.toByteArray();
    }

    private static List<JsonNode> records(String csv, RecordFormat format) {
        List<JsonNode> out = new ArrayList<>();
        RecordDecoder.csv(csv, format, out::add);
        return out;
    }

    @Test
    void csvIsReadLineByLineWithQuotesDelimiterAndHeaderChoices() {
        RecordFormat comma = format(FormatKind.CSV, null, null, null, null, null, null);
        assertThat(records("﻿code,name\r\n1,\"a,b\"\n2,\"say \"\"hi\"\"\"\n\n3,\"two\nlines\"\n", comma))
                .extracting(JsonNode::toString).containsExactly(
                        "{\"code\":\"1\",\"name\":\"a,b\"}", "{\"code\":\"2\",\"name\":\"say \\\"hi\\\"\"}",
                        "{\"code\":\"3\",\"name\":\"two\\nlines\"}");

        assertThat(records("1\t2\n3\t4\n", format(FormatKind.CSV, "\\t", false, null, null, null, null)))
                .extracting(JsonNode::toString).containsExactly("{\"c1\":\"1\",\"c2\":\"2\"}", "{\"c1\":\"3\",\"c2\":\"4\"}");
        assertThat(records("a;b\n1;;\n", format(FormatKind.CSV, ";", null, null, null, null, null)))
                .extracting(JsonNode::toString).containsExactly("{\"a\":\"1\",\"b\":\"\",\"c3\":\"\"}");
    }

    @Test
    void aBrokenCsvFailsWithoutQuotingItsValues() {
        RecordFormat comma = format(FormatKind.CSV, null, null, null, null, null, null);
        assertThatThrownBy(() -> records("a,b\n1,\"secret value\n", comma)).isInstanceOf(PipelineRunFailure.class)
                .hasMessageContaining("따옴표").hasMessageNotContaining("secret");
        assertThatThrownBy(() -> records("a,a\n1,2\n", comma)).isInstanceOf(PipelineRunFailure.class)
                .hasMessageContaining("같은 칸 이름");
    }

    @Test
    void aBrokenXmlFailsWithItsPositionAndWithoutQuotingItsValues() {
        RecordFormat xml = format(FormatKind.XML, null, null, null, null, null, null);
        for (String broken : List.of("<r>\n<n>Kim&Lee7788</n></r>", "<r>\n<n>Kim&Lee7788;</n></r>",
                "<r>\n<n a=\"Kim&Lee7788\"/></r>", "<r>\n<n>Kim<Lee7788</n></r>")) {
            assertThatThrownBy(() -> RecordDecoder.xml(new java.io.StringReader(broken), "r.n", n -> { }))
                    .isInstanceOf(PipelineRunFailure.class).hasMessageContaining("줄 2").hasMessageNotContaining("Lee");
            assertThatThrownBy(() -> xmlJson(broken, StandardCharsets.UTF_8, xml))
                    .isInstanceOf(PipelineRunFailure.class).hasMessageContaining("줄 2").hasMessageNotContaining("Lee");
        }
    }

    @Test
    void xmlBecomesATreeWhoseRepeatedElementsAreAnArrayAndWhoseAttributesAreAtNames() {
        JsonNode tree = RecordDecoder.xml(new java.io.StringReader(
                "<r><i id=\"1\"><n>a</n></i><i id=\"2\"><n>b</n></i><one><n>x</n></one><e/></r>"), null, null);

        assertThat(tree.toString()).isEqualTo("{\"r\":{\"i\":[{\"@id\":\"1\",\"n\":\"a\"},{\"@id\":\"2\",\"n\":\"b\"}],"
                + "\"one\":{\"n\":\"x\"},\"e\":\"\"}}");
    }

    @Test
    void xmlRecordsAreStreamedByPathAndAMissingPathFails() {
        List<String> seen = new ArrayList<>();
        RecordDecoder.xml(new java.io.StringReader(CORP_XML), "result.list", n -> seen.add(n.get("corp_code").asText()));
        assertThat(seen).containsExactly("00126380", "00000001");
        assertThatThrownBy(() -> RecordDecoder.xml(new java.io.StringReader(CORP_XML), "result.nothing", n -> { }))
                .isInstanceOf(PipelineRunFailure.class).hasMessageContaining("result.nothing");
    }

    @Test
    void anXmlDoctypeAndExternalEntityAreNotRead() {
        String xxe = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY x SYSTEM \"file:///etc/hostname\">]><r><v>&x;</v></r>";
        try {
            JsonNode tree = RecordDecoder.xml(new java.io.StringReader(xxe), null, null);
            assertThat(tree.toString()).doesNotContain("/etc").doesNotMatch(".*[a-z0-9]{8,}.*\\n.*");
        } catch (PipelineRunFailure refused) {
            assertThat(refused.getMessage()).contains("XML");
        }
    }

    @Test
    void zipHoldingXmlIsUnpackedAndReadAsRecordsThroughTheHttpSource() throws IOException {
        byte[] body = zip("corpCode.xml", CORP_XML);
        Fetched got = fetch(body, "application/x-zip-compressed", format(FormatKind.XML, null, null, null, null,
                ArchiveKind.ZIP, null), "result.list");

        assertThat(got.pages).hasSize(1);
        Page page = new RecordTransformer(JSON, List.of(Column.of("corp_code", NeutralType.TEXT, 8, null, null, null, null),
                Column.of("stock_code", NeutralType.TEXT, 6, null, null, null, null)), "result.list")
                .httpPage(got.pages.get(0), 1);
        assertThat(page.bad()).isEmpty();
        assertThat(page.records()).extracting(r -> r.values()[0]).containsExactly("00126380", "00000001");
    }

    @Test
    void xmlWithNoCharsetNamedFallsBackWhenItsDeclaredOrDefaultCharsetCannotReadIt() {
        RecordFormat cp949 = format(FormatKind.XML, null, null, null, "CP949", null, null);
        Charset ms949 = Charset.forName("MS949");

        assertThat(xmlJson("<r><n>한글</n></r>", ms949, cp949)).isEqualTo("{\"r\":{\"n\":\"한글\"}}");
        assertThat(xmlJson("<한글>값</한글>", ms949, cp949)).isEqualTo("{\"한글\":\"값\"}");
        // EUC-KR 에 없는 글자다. Java 의 "CP949" 는 IBM949 라 이 글자가 없어 MS949 로 적는다.
        assertThat(xmlJson("<?xml version=\"1.0\" encoding=\"EUC-KR\"?><r><n>똠</n></r>", ms949,
                format(FormatKind.XML, null, null, null, "MS949", null, null)))
                .isEqualTo("{\"r\":{\"n\":\"똠\"}}");
        // 처음 글자 집합으로 읽히면 fallback 을 쓰지 않는다.
        assertThat(xmlJson("<r><n>한글</n></r>", StandardCharsets.UTF_8, cp949)).isEqualTo("{\"r\":{\"n\":\"한글\"}}");
        assertThat(xmlJson("<?xml version=\"1.0\" encoding=\"UTF-16\"?><r><n>한글</n></r>", StandardCharsets.UTF_16, cp949))
                .isEqualTo("{\"r\":{\"n\":\"한글\"}}");
        assertThat(xmlJson("\uFEFF<?xml version=\"1.0\" encoding=\"UTF-16\"?><r><n>한글</n></r>", StandardCharsets.UTF_16LE, cp949))
                .isEqualTo("{\"r\":{\"n\":\"한글\"}}");

        assertThatThrownBy(() -> xmlJson("<r><n>한글</n></r>", ms949, format(FormatKind.XML, null, null, null, null, null, null)))
                .isInstanceOf(PipelineRunFailure.class);
    }

    private static String xmlJson(String xml, Charset written, RecordFormat format) {
        return RecordDecoder.toJson(xml.getBytes(written), format, 1024, JSON);
    }

    @Test
    void gzCsvInCp949FallsBackWhenUtf8CannotReadItAndANonTextTypeIsAcceptedOnlyWhenDeclared() throws IOException {
        String csv = "code,name\n1,한글\n";
        byte[] cp949 = gzipBytes(csv.getBytes(Charset.forName("MS949")));
        Fetched got = fetch(cp949, "application/octet-stream",
                format(FormatKind.CSV, null, null, "UTF-8", "CP949", ArchiveKind.GZIP, null), null);
        assertThat(got.pages.get(0)).isEqualTo("[{\"code\":\"1\",\"name\":\"한글\"}]");

        assertThatThrownBy(() -> fetch(cp949, "application/octet-stream", null, null)).isInstanceOf(PipelineRunFailure.class)
                .hasMessageContaining("글이 아닙니다");
        assertThatThrownBy(() -> fetch(cp949, "application/octet-stream",
                format(FormatKind.CSV, null, null, "UTF-8", null, ArchiveKind.GZIP, null), null))
                .isInstanceOf(PipelineRunFailure.class).hasMessageContaining("글자 집합");
    }

    @Test
    void aZipWithSeveralFilesNeedsTheNamedOneAndAnArchiveOverTheLimitFails() throws IOException {
        byte[] two = zip("a.csv", "x\n1\n", "b.csv", "x\n2\n");
        assertThatThrownBy(() -> RecordDecoder.unpack(two, ArchiveKind.ZIP, null, 1024))
                .isInstanceOf(PipelineRunFailure.class).hasMessageContaining("a.csv").hasMessageContaining("b.csv");
        assertThat(new String(RecordDecoder.unpack(two, ArchiveKind.ZIP, "b.csv", 1024), StandardCharsets.UTF_8))
                .isEqualTo("x\n2\n");
        assertThatThrownBy(() -> RecordDecoder.unpack(two, ArchiveKind.ZIP, "c.csv", 1024))
                .isInstanceOf(PipelineRunFailure.class).hasMessageContaining("c.csv");

        byte[] bomb = gzip("0".repeat(100_000));
        assertThat(bomb.length).isLessThan(1000);
        assertThatThrownBy(() -> RecordDecoder.unpack(bomb, ArchiveKind.GZIP, null, 50_000))
                .isInstanceOf(PipelineRunFailure.class).hasMessageContaining("상한");
    }

    // ── 받침 ──────────────────────────────────────────────────────────────────

    private record Fetched(List<String> pages) {
    }

    private static byte[] gzipBytes(byte[] raw) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write(raw);
        }
        return out.toByteArray();
    }

    private static Fetched fetch(byte[] body, String contentType, RecordFormat format, String recordsPath) {
        EgressHttpClient egress = new EgressHttpClient(1000) {
            @Override
            public HttpResponse<byte[]> sendBytes(EgressTarget target, String method, String url, byte[] b,
                                                  Map<String, String> headers, long readTimeoutMs) {
                return response(body, contentType);
            }
        };
        HttpSource src = new HttpSource("GET", "https://api.example.com/corp", null, null, null, KeyPlacement.NONE, null,
                null, recordsPath, null, null, format);
        List<String> pages = new ArrayList<>();
        new HttpSourceFetcher(egress, JSON, ms -> { }, 5, 1000, 1).fetch(src, null, VARS,
                (page, text) -> pages.add(text));
        return new Fetched(pages);
    }

    private static HttpResponse<byte[]> response(byte[] body, String contentType) {
        return new HttpResponse<>() {
            public int statusCode() { return 200; }
            public HttpRequest request() { return null; }
            public Optional<HttpResponse<byte[]>> previousResponse() { return Optional.empty(); }
            public HttpHeaders headers() {
                return HttpHeaders.of(Map.of("Content-Type", List.of(contentType)), (a, b) -> true);
            }
            public byte[] body() { return body; }
            public Optional<SSLSession> sslSession() { return Optional.empty(); }
            public URI uri() { return URI.create("https://api.example.com/corp"); }
            public HttpClient.Version version() { return HttpClient.Version.HTTP_1_1; }
        };
    }
}
