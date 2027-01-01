package com.daquv.quviweb.links;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviweb.requestid.RequestIdFilter;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The old report HTML address an outside system fetched with a key ({@code /custom-report/{id}/report.html}). Reports are
 * Apps now and an app is not a file at an address, so the answer is 410 with a sentence saying so — not a bare 404
 * the caller cannot tell from a wrong address.
 */
@RestController
public class OldReportFileController {

    private static final Logger log = LoggerFactory.getLogger(OldReportFileController.class);

    static final String MESSAGE = "Reports are apps now; this report address no longer serves the report's HTML.";

    @GetMapping("/custom-report/{reportId}/report.html")
    public ResponseEntity<String> gone(@PathVariable String reportId, HttpServletRequest request) {
        String errorId = RequestIdFilter.of(request);
        log.info("old report address asked for [error ID: {}]", errorId);
        return ResponseEntity.status(HttpStatus.GONE).contentType(MediaType.APPLICATION_JSON)
                .body("{\"success\":false,\"message\":\"" + MESSAGE + "\",\"errorId\":\"" + errorId + "\"}");
    }
}
