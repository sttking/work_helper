package com.daquv.quvi;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.support.SpringBootServletInitializer;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

import com.daquv.quvi.config.LogSourceProperties;

@Slf4j
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@ComponentScan(basePackages = {"com.daquv.quvi"})
// 기능 entity(Query Guard·브라우저 채널)도 quvi.query-guard.enabled·quvi.chat.enabled 와 무관하게 여기서 항상 등록한다 —
// flag 는 bean 만 끄고 schema 검증 범위는 줄이지 않는다(data_layer I17). 조건부 config 에 @EntityScan 을 두면
// 꺼진 배포의 손 DDL 에서 그 table 이 빠져도 기동이 통과하고, 다시 켤 때에야 깨진다.
@EntityScan(basePackages = {"com.daquv.quvi.entity", "com.daquv.quvi.chat.entity"})
@EnableScheduling
@EnableAsync
@EnableConfigurationProperties(LogSourceProperties.class)
// 외장 WAS(WAR)도 이 class 를 그대로 entry 로 쓴다 — 내장 톰캣(jar·image)은 initializer 를 부르지 않아 무해하다.
// 채널마다 이 파일을 고쳐 빌드하면 "고객사가 받은 것"을 태그로 말할 수 없다.
public class QuviApplication extends SpringBootServletInitializer {

    @Override
    protected SpringApplicationBuilder configure(SpringApplicationBuilder builder) {
        return builder.sources(QuviApplication.class);
    }

    // entry 는 하나뿐이다 — Spring server. 운영자 진입(브라우저 콘솔·MCP)이 둘 다 HTTP 계열이라
    // 별도 entry 를 만들 이유가 없다.
    public static void main(String[] args) {
        log.info("\n"
                + " ██████╗ ██╗   ██╗██╗   ██╗██╗\n"
                + "██╔═══██╗██║   ██║██║   ██║██║\n"
                + "██║   ██║██║   ██║██║   ██║██║\n"
                + "██║▄▄ ██║██║   ██║╚██╗ ██╔╝██║\n"
                + "╚██████╔╝╚██████╔╝ ╚████╔╝ ██║\n"
                + " ╚══▀▀═╝  ╚═════╝   ╚═══╝  ╚═╝");
        SpringApplication.run(QuviApplication.class, args);
    }
}
