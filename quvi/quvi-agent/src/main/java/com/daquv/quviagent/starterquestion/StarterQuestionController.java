package com.daquv.quviagent.starterquestion;

import java.util.Optional;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.apps.AppStarters;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.group.Memberships;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.identity.PersonMcpTokens;
import com.daquv.quviagent.identity.PersonRuns;
import com.daquv.quviagent.mcp.AttachedServers;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.ToolRules;

/**
 * 계약 {@code web-agent/starter-question-list} 의 면 — 빈 대화가 읽는 목록. 읽기만 있다: 문장은 앱 매니페스트의 한 칸, 그 사람의
 * Universe(quvi)의 것이라 고치는 길은 그쪽의 것이다. 부른 사람은 신원 토큰이 정한다.
 */
@RestController
class StarterQuestionController {

    static final String PATH = "/api/starter-questions";

    private final IdentityVerifier identity;
    private final StarterQuestions starterQuestions;

    StarterQuestionController(IdentityVerifier identity, AppStarters apps, Relay relay,
                              PersonRuns runs, PersonMcpTokens mcpTokens, AttachedServers servers,
                              Memberships memberships) {
        this.identity = identity;
        this.starterQuestions = new StarterQuestions(apps::forPerson,
                new ServerPromptStarterQuestions(relay, runs, mcpTokens, servers, person -> {
                    Memberships.Restrictions r = memberships.restrictions(person, null);
                    return new ToolRules(r.toolsOff(), r.toolsAsk(), r.serversOff());
                }));
    }

    @GetMapping(PATH)
    ResponseEntity<?> mine(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new ErrorEnvelope("auth.required", "identity token required", null, null));
        }
        return ResponseEntity.ok(starterQuestions.forPerson(person.get()));
    }
}
