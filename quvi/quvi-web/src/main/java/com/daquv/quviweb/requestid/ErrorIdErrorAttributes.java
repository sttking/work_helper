package com.daquv.quviweb.requestid;

import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.error.ErrorAttributeOptions;
import org.springframework.boot.web.servlet.error.DefaultErrorAttributes;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.WebRequest;

/** Puts the error ID in the framework's own error body ({@code /error}); a server error also gets a fixed sentence ending with it. */
@Component
public class ErrorIdErrorAttributes extends DefaultErrorAttributes {

    private static final Logger log = LoggerFactory.getLogger(ErrorIdErrorAttributes.class);

    static final String SERVER_ERROR = "the request could not be served";

    @Override
    public Map<String, Object> getErrorAttributes(WebRequest request, ErrorAttributeOptions options) {
        Map<String, Object> attributes = super.getErrorAttributes(request, options);
        // The error dispatch runs after the filter emptied the MDC, so the ID comes from the request attribute it left.
        if (!(request.getAttribute(RequestIdFilter.KEY, RequestAttributes.SCOPE_REQUEST) instanceof String errorId)) {
            return attributes;
        }
        attributes.put("errorId", errorId);
        if (attributes.get("status") instanceof Integer status && status >= 500) {
            log.error("request failed with {} [error ID: {}]", status, errorId, getError(request));
            attributes.put("message", SERVER_ERROR + " (error ID: " + errorId + ")");
        } else {
            log.info("request refused with {} [error ID: {}]", attributes.get("status"), errorId);
        }
        return attributes;
    }
}
