package com.daquv.quviagent.relay;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.JsonNode;

/** 오케스트레이터가 붙는 고정 주소({@link RelayFace#PATH}). */
@RestController
class RelayController {

    private final RelayFace face;

    RelayController(RelayFace face) {
        this.face = face;
    }

    @PostMapping(path = RelayFace.PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<JsonNode> post(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                  @RequestBody JsonNode body) {
        RelayFace.Reply reply = face.handle(auth, body);
        ResponseEntity.BodyBuilder out = ResponseEntity.status(reply.status());
        if (reply.status() == HttpStatus.UNAUTHORIZED.value()) {
            out.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        return reply.body() == null ? out.build() : out.contentType(MediaType.APPLICATION_JSON).body(reply.body());
    }
}
