package com.daquv.quviweb.links;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import com.daquv.quviweb.agent.AgentResultFileTicket;
import com.daquv.quviweb.requestid.RequestIdFilter;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * The result file links already sent out ({@code /files/{rows,workspace,notified}/{token}}). The link's signature, expiry
 * and what the person may open are quvi-data's to judge; this server only carries who is asking. The address answers the
 * link screen, which trades the person's access token for a ticket at {@code POST /api/result-files/ticket} and comes
 * back with it; with a ticket the file is relayed from quvi-data, which takes the ticket as that person's own token. A
 * ticket this server cannot read opens nothing: quvi-data refuses it.
 */
@Controller
public class ResultFileController {

    private static final Logger log = LoggerFactory.getLogger(ResultFileController.class);

    static final String UNAVAILABLE = "/link-unavailable";
    private static final Set<String> KINDS = Set.of("rows", "workspace", "notified");
    // A token goes into the path to quvi-data as it is, so only what a signed token is made of may pass.
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9._~-]{1,4096}");
    // A ticket goes into a header as it is, so only what a signed JWT is made of may pass.
    private static final Pattern TICKET = Pattern.compile("[A-Za-z0-9._~-]{1,4096}");
    // The mark that the person opened this on their own screen — quvi-data's name.
    private static final String OWN_SCREEN_HEADER = "X-Quvi-Chat-Screen";
    private static final String[] PASSED_BACK = {HttpHeaders.CONTENT_TYPE, HttpHeaders.CONTENT_DISPOSITION,
            HttpHeaders.CONTENT_LENGTH};

    private final ResultFileSettings settings;
    private final AgentResultFileTicket tickets;
    private final HttpClient client;

    public ResultFileController(ResultFileSettings settings, AgentResultFileTicket tickets) {
        this.settings = settings;
        this.tickets = tickets;
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(settings.connectTimeout())
                .build();
    }

    public record TicketRequest(String kind, String token) {
    }

    @PostMapping(path = "/api/result-files/ticket", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, String>> ticket(@RequestBody TicketRequest body, HttpServletRequest request) {
        if (body == null || !validLink(body.kind(), body.token())) {
            return ResponseEntity.badRequest().build();
        }
        // Asked first even when links are not served: a person who is not signed in is sent to sign in, not told "unreachable".
        AgentResultFileTicket.Answer answer = tickets.askFor(request);
        if (answer.refusal() == AgentResultFileTicket.Refusal.NOT_SIGNED_IN) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (!settings.configured() || answer.ticket() == null) {
            // The answer has no body: the link screen reads the ID from the response header.
            log.warn("result file ticket not given: {} [error ID: {}]",
                    settings.configured() ? answer.refusal() : "no quvi-data address is configured", RequestIdFilter.of(request));
        }
        if (!settings.configured() || answer.refusal() == AgentResultFileTicket.Refusal.UNREACHABLE) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        if (answer.ticket() == null) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).build();
        }
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(Map.of("ticket", answer.ticket()));
    }

    @GetMapping("/files/{kind}/{token}")
    public void open(@PathVariable String kind, @PathVariable String token,
                     @RequestParam(required = false) String ticket, HttpServletRequest request,
                     HttpServletResponse response) throws IOException, ServletException {
        if (!validLink(kind, token)) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        if (ticket == null) {
            request.getRequestDispatcher("/index.html").forward(request, response);
            return;
        }
        if (!TICKET.matcher(ticket).matches()) {
            moved(request, response, "failed");
            return;
        }
        relay(kind, token, ticket, request, response);
    }

    private void relay(String kind, String token, String ticket, HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        if (!settings.configured()) {
            moved(request, response, "unreachable");
            return;
        }
        HttpRequest upstream = HttpRequest.newBuilder(URI.create(settings.dataUrl() + "/files/" + kind + "/" + token))
                .timeout(settings.responseTimeout())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + ticket)
                .header(OWN_SCREEN_HEADER, "true")
                .header(RequestIdFilter.HEADER, RequestIdFilter.of(request))
                .GET().build();
        HttpResponse<InputStream> answer;
        try {
            answer = client.send(upstream, HttpResponse.BodyHandlers.ofInputStream());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            moved(request, response, "unreachable");
            return;
        } catch (IOException e) {
            // The exception text names the target, which carries the link's signature — the class alone is logged.
            log.warn("result file link relay failed: {}", e.getClass().getSimpleName());
            moved(request, response, "unreachable");
            return;
        }
        try (InputStream body = answer.body()) {
            int status = answer.statusCode();
            if (status < 200 || status >= 300) {
                moved(request, response, reasonOf(status));
                return;
            }
            response.setStatus(HttpServletResponse.SC_OK);
            for (String name : PASSED_BACK) {
                answer.headers().firstValue(name).ifPresent(value -> response.setHeader(name, value));
            }
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            // A file cut short must not end as a whole one: a failure while copying drops the connection.
            body.transferTo(response.getOutputStream());
        }
    }

    // 502·503·504 are quvi-data starting up or a hop that could not reach it — the same "try again in a moment" as not reaching it.
    static String reasonOf(int status) {
        if (status == 401 || status == 403) {
            return "refused";
        }
        if (status == 404) {
            return "gone";
        }
        return status == 502 || status == 503 || status == 504 ? "unreachable" : "failed";
    }

    private static void moved(HttpServletRequest request, HttpServletResponse response, String reason) {
        String errorId = RequestIdFilter.of(request);
        log.info("result file link not opened: {} [error ID: {}]", reason, errorId);
        response.setStatus(HttpServletResponse.SC_SEE_OTHER);
        response.setHeader(HttpHeaders.LOCATION,
                UNAVAILABLE + "?reason=" + URLEncoder.encode(reason, StandardCharsets.UTF_8)
                        + "&errorId=" + URLEncoder.encode(errorId, StandardCharsets.UTF_8));
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    }

    private static boolean validLink(String kind, String token) {
        return kind != null && token != null && KINDS.contains(kind) && TOKEN.matcher(token).matches();
    }
}
