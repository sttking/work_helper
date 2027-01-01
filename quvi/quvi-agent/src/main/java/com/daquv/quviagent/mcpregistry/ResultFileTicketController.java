package com.daquv.quviagent.mcpregistry;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.identity.RegisteredServerTokens;
import com.daquv.quviagent.mcp.McpServer;

/**
 * The token a signed-in person opens a result file link with — the data surface of the registered quvi-data, minted for
 * that person and living {@link #LIFETIME}. quring-web relays the link to quvi-data with it, so quvi-data judges the link as
 * that person and quring-web holds no key that can call as anyone.
 *
 * <p>Only a server that trusts quring as its authorization server has such a token; with none registered, or one that
 * asks for the person's own grant, the answer is 503 and the link screen says the server cannot be reached.
 */
@RestController
class ResultFileTicketController {

    static final String PATH = "/api/result-file-ticket";
    static final Duration LIFETIME = Duration.ofSeconds(60);
    // The data surface of quvi-data, wherever its context path puts it.
    private static final String DATA_SURFACE = "/mcp/data";
    private static final String DATA_SERVER_NAME = "quvi-data";

    record Ticket(String ticket, long expiresIn) {
    }

    private final ObjectProvider<IdentityVerifier> identity;
    private final McpServers servers;
    private final RegisteredServerTokens tokens;

    ResultFileTicketController(ObjectProvider<IdentityVerifier> identity, McpServers servers,
                               RegisteredServerTokens tokens) {
        this.identity = identity;
        this.servers = servers;
        this.tokens = tokens;
    }

    @PostMapping(PATH)
    ResponseEntity<?> ticket(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        IdentityVerifier verifier = identity.getIfAvailable();
        Optional<PersonKey> person = verifier == null ? Optional.empty() : verifier.verify(auth);
        if (person.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new ErrorEnvelope("auth.required", "identity token required", null, null));
        }
        Optional<McpServer> data = dataServer();
        if (data.isEmpty()) {
            return refused(HttpStatus.SERVICE_UNAVAILABLE, "result-file.unavailable",
                    "no registered server takes this server's token on its data surface");
        }
        Optional<String> ticket = tokens.mintFor(person.get().userId(), data.get().audience(), Set.of(), LIFETIME);
        if (ticket.isEmpty()) {
            return refused(HttpStatus.FORBIDDEN, "auth.refused", "the account cannot be used");
        }
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").contentType(MediaType.APPLICATION_JSON)
                .body(new Ticket(ticket.get(), LIFETIME.toSeconds()));
    }

    private Optional<McpServer> dataServer() {
        List<McpServer> surfaces = servers.attachable().stream()
                .filter(McpServer::quringIssued)
                .filter(s -> s.audience().endsWith(DATA_SURFACE))
                .toList();
        if (surfaces.size() <= 1) {
            return surfaces.stream().findFirst();
        }
        return surfaces.stream().filter(s -> DATA_SERVER_NAME.equals(s.name())).findFirst();
    }

    private static ResponseEntity<ErrorEnvelope> refused(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(code, message, null, null));
    }
}
