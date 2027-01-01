package com.daquv.quvi.util;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.PropertySourcesPropertyResolver;
import org.springframework.core.io.FileSystemResource;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 제품 존과 Hibernate 가 DB 에 벽시계 시각을 쓰는 존은 같다. lease 만료·시간 묶음은 DB 에 적힌
 * 시각을 제품 존으로 읽으므로, 한쪽만 바뀌면 오류 없이 어긋난다.
 */
class ProductZoneMatchesHibernateTest {

    @Test
    void hibernateWritesInProductZone() throws IOException {
        MutablePropertySources sources = new MutablePropertySources();
        for (PropertySource<?> source : new YamlPropertySourceLoader()
                .load("application", new FileSystemResource("src/main/resources/application.yml"))) {
            sources.addLast(source);
        }

        assertThat(new PropertySourcesPropertyResolver(sources)
                .getProperty("spring.jpa.properties.hibernate.jdbc.time_zone"))
                .isEqualTo(ProductZone.ID);
    }
}
