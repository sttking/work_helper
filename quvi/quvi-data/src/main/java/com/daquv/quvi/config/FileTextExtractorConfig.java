package com.daquv.quvi.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.daquv.quvi.fileextract.FileTextExtractor;
import com.daquv.quvi.fileextract.ZipBombGuard;

import jakarta.annotation.PostConstruct;

/**
 * {@link FileTextExtractor} 는 자족 레이어라 Spring 을 모른다 — 노브를 읽어 주입하는 자리가 여기다.
 */
@Configuration
public class FileTextExtractorConfig {

    // 상한은 JVM 전역이다 — 여는 자리마다 apply() 를 부르는 계약은 새 호출자가 잊으면 깨지므로, 어떤 OOXML 보다 먼저 기동 때 건다.
    @PostConstruct
    void applyZipBombGuard() {
        ZipBombGuard.apply();
    }

    @Bean
    public FileTextExtractor fileTextExtractor(
            @Value("${quvi.attachment-staging.document-extract-min-chars:16}") int minChars) {
        return new FileTextExtractor(minChars);
    }
}
