package com.daquv.quvi.config.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.Authentication;

public interface AuthenticationStrategy {

    Authentication authenticate(HttpServletRequest request);
}
