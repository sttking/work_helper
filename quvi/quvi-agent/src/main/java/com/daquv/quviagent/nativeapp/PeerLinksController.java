package com.daquv.quviagent.nativeapp;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.InstanceKey;

/** Tells the other instance which apps of a person are linked here. Only these — never one linked to yet another. */
@RestController
class PeerLinksController {

    static final String PATH = "/internal/instance/links";

    private final NativeLinks links;
    private final AgentInstance self;
    private final InstanceKey key;

    PeerLinksController(NativeLinks links, AgentInstance self, InstanceKey key) {
        this.links = links;
        this.self = self;
        this.key = key;
    }

    @GetMapping(PATH)
    ResponseEntity<PeerLinks.Answer> links(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                                           @RequestParam("user") String user) {
        if (!key.matches(authorization)) {
            return ResponseEntity.status(key.isSet() ? 401 : 404).build();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new PeerLinks.Answer(self.instanceId(), self.bootId(), links.devices(user)));
    }
}
