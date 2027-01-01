package com.daquv.quvi.config.security;

import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

@Component
@Getter
public class CorsProperties {

    @Value("${cors.allowed-origins}")
    private String allowedOriginsString;

    private List<String> allowedOrigins;
    private String[] allowedOriginsArray;

    @PostConstruct
    void init() {
        this.allowedOrigins = Arrays.stream(allowedOriginsString.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .collect(Collectors.toList());
        this.allowedOriginsArray = allowedOrigins.toArray(new String[0]);
    }
}
