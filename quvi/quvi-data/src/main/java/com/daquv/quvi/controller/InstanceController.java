package com.daquv.quvi.controller;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.config.filter.InFlightRequests;
import com.daquv.quvi.config.filter.ProbePaths;
import com.daquv.quvi.dto.common.InstanceStateResponse;
import com.daquv.quvi.service.scheduler.WorkHeldHere;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

/**
 * 배포가 instance 를 바꿔 끼울 때 부르는 문 — 앞단에서 뺀 instance 를 멈춰도 되는지 묻는다. 비밀값은 이 문의 것 하나이고 정하지 않은
 * 배포에서는 경로가 없는 것처럼 404 다. instance 마다 직접 부른다: 앞의 프록시를 지나면 누가 답하는지 모른다.
 */
@RestController
public class InstanceController {

    private static final String BEARER = "Bearer ";

    private final InstanceIdProvider self;
    private final InFlightRequests requests;
    private final List<WorkHeldHere> work;
    private final byte[] key;

    public InstanceController(InstanceIdProvider self, InFlightRequests requests, List<WorkHeldHere> work,
                              @Value("${quvi.instance-key:}") String key) {
        this.self = self;
        this.requests = requests;
        this.work = work;
        this.key = (key == null ? "" : key.strip()).getBytes(StandardCharsets.UTF_8);
    }

    @GetMapping(ProbePaths.INSTANCE)
    public ResponseEntity<InstanceStateResponse> state(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (key.length == 0) {
            return refuse(HttpStatus.NOT_FOUND);
        }
        String given = authorization != null && authorization.startsWith(BEARER)
                ? authorization.substring(BEARER.length()).strip() : "";
        if (!MessageDigest.isEqual(given.getBytes(StandardCharsets.UTF_8), key)) {
            return refuse(HttpStatus.UNAUTHORIZED);
        }
        int open = requests.count();
        long jobs = work.stream().mapToLong(WorkHeldHere::heldHere).sum();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new InstanceStateResponse(self.get(), self.bootId(), open, jobs, open == 0 && jobs == 0));
    }

    private static ResponseEntity<InstanceStateResponse> refuse(HttpStatus status) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).build();
    }
}
