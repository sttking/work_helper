package com.daquv.quviweb.links;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviweb.requestid.RequestIdFilter;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The door an outside approval system calls back with a decision. This server does not authenticate it — quvi-data
 * measures the signature over the body. The body's bytes and the three signature headers go to quvi-data as received and
 * its answer (status and body) comes back as it is.
 *
 * <p>The body is never read or rewritten: the signature is over the received bytes, so one changed byte breaks it. The
 * target path is built from a fixed constant and a checked id, never from the request URI.
 */
@RestController
public class ApprovalCallbackController {

    private static final Logger log = LoggerFactory.getLogger(ApprovalCallbackController.class);

    static final List<String> SIGNATURE_HEADERS = List.of("webhook-id", "webhook-timestamp", "webhook-signature");

    // A floor for memory, not a limit on the body — quvi-data judges the limit and an oversized body. A longer body is
    // cut and passed on, and the cut one does not match its signature, so quvi-data refuses it.
    static final int FORWARD_LIMIT_BYTES = 64 * 1024;

    static final String UNREACHABLE = "could not reach the service that takes approval decisions";

    private static final Pattern REQUEST_ID = Pattern.compile("[A-Za-z0-9._~-]{1,128}");

    private final ResultFileSettings settings;
    private final HttpClient client;

    public ApprovalCallbackController(ResultFileSettings settings) {
        this.settings = settings;
        this.client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(settings.connectTimeout()).build();
    }

    @PostMapping("/approval-callback/{requestId}")
    public ResponseEntity<byte[]> receive(@PathVariable String requestId, HttpServletRequest request) throws IOException {
        if (!REQUEST_ID.matcher(requestId).matches()) {
            return ResponseEntity.notFound().build();
        }
        byte[] body;
        try (InputStream in = request.getInputStream()) {
            body = in.readNBytes(FORWARD_LIMIT_BYTES);
        }
        String errorId = RequestIdFilter.of(request);
        if (settings.dataUrl().isEmpty()) {
            log.warn("approval callback not relayed: no quvi-data address is configured [error ID: {}]", errorId);
            return unreachable(errorId);
        }
        HttpRequest.Builder upstream = HttpRequest.newBuilder(URI.create(settings.dataUrl() + "/approval-callback/" + requestId))
                .timeout(settings.responseTimeout())
                .header(HttpHeaders.CONTENT_TYPE, contentTypeOf(request).toString())
                .header(RequestIdFilter.HEADER, errorId)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body));
        for (String name : SIGNATURE_HEADERS) {
            String value = request.getHeader(name);
            if (value != null) {
                upstream.header(name, value);
            }
        }
        HttpResponse<byte[]> answer;
        try {
            answer = client.send(upstream.build(), HttpResponse.BodyHandlers.ofByteArray());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("approval callback relay interrupted [error ID: {}]", errorId);
            return unreachable(errorId);
        } catch (IOException e) {
            // The exception text may carry the request's headers (the signature) — the class alone is logged.
            log.warn("approval callback relay failed: {} [error ID: {}]", e.getClass().getSimpleName(), errorId);
            return unreachable(errorId);
        }
        ResponseEntity.BodyBuilder out = ResponseEntity.status(answer.statusCode());
        answer.headers().firstValue(HttpHeaders.CONTENT_TYPE).ifPresent(type -> out.header(HttpHeaders.CONTENT_TYPE, type));
        return out.body(answer.body());
    }

    private static ResponseEntity<byte[]> unreachable(String errorId) {
        String body = "{\"success\":false,\"message\":\"" + UNREACHABLE + " (error ID: " + errorId + ")\",\"errorId\":\"" + errorId + "\"}";
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).contentType(MediaType.APPLICATION_JSON)
                .body(body.getBytes(StandardCharsets.UTF_8));
    }

    // The signature is over bytes, so the body's format is quvi-data's to read — with no usable Content-Type, JSON.
    private static MediaType contentTypeOf(HttpServletRequest request) {
        String declared = request.getContentType();
        try {
            return declared == null ? MediaType.APPLICATION_JSON : MediaType.parseMediaType(declared);
        } catch (RuntimeException e) {
            return MediaType.APPLICATION_JSON;
        }
    }
}
