package com.daquv.quviagent.session;

import java.io.IOException;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.sandbox.SandboxAddresses;

/**
 * 샌드박스 VM 밖에서 도는 서비스가 컨테이너의 IP 로 그 컨테이너의 대화 id 를 묻는 읽기 전용 문 — 엔진의 컨테이너 목록을 읽지 못하는
 * 서비스를 위해서다. 비밀값은 {@link SessionOwnerController} 와 같은 것이고, 컨테이너 단계가 아닌 배포에서는 컨테이너가 없으니 404 다.
 */
@RestController
class SandboxAddressController {

    static final String PATH = "/internal/sandboxes";

    private final ObjectProvider<SandboxAddresses> addresses;
    private final InternalDoorKey key;

    SandboxAddressController(ObjectProvider<SandboxAddresses> addresses, InternalDoorKey key) {
        this.addresses = addresses;
        this.key = key;
    }

    record Answer(String conversation) {
    }

    @GetMapping(PATH)
    ResponseEntity<?> find(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                           @RequestParam(value = "address", required = false) String address) {
        ResponseEntity<?> refusal = key.refusal(authorization);
        if (refusal != null) {
            return refusal;
        }
        if (address == null || !SandboxAddresses.isAddress(address)) {
            return InternalDoorKey.refuse(HttpStatus.BAD_REQUEST, "sandbox.address", "address is a container's IP");
        }
        SandboxAddresses known = addresses.getIfAvailable();
        if (known == null) {
            return InternalDoorKey.refuse(HttpStatus.NOT_FOUND, "sandbox.notFound", "no such sandbox");
        }
        try {
            return known.conversationAt(address)
                    .<ResponseEntity<?>>map(id -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Answer(id)))
                    .orElseGet(() -> InternalDoorKey.refuse(HttpStatus.NOT_FOUND, "sandbox.notFound", "no such sandbox"));
        } catch (IOException e) {
            return InternalDoorKey.refuse(HttpStatus.SERVICE_UNAVAILABLE, "sandbox.unavailable",
                    "the sandbox runtime does not answer");
        }
    }
}
