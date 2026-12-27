package com.lhakpa.stock_analyzer11102026.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.PropertiesPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The app has no login, so by default it must listen on this computer only. */
class ServerAddressTest {

    static StandardEnvironment environment(Map<String, Object> overrides) throws Exception {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("overrides", overrides));
        new PropertiesPropertySourceLoader().load("app", new ClassPathResource("application.properties"))
                .forEach(env.getPropertySources()::addLast);
        return env;
    }

    @Test
    void listensOnLoopbackOnlyByDefault() throws Exception {
        assertThat(environment(Map.of()).getProperty("server.address")).isEqualTo("127.0.0.1");
    }

    @Test
    void serverAddressCanBeOverridden() throws Exception {
        assertThat(environment(Map.of("SERVER_ADDRESS", "0.0.0.0")).getProperty("server.address"))
                .isEqualTo("0.0.0.0");
    }
}
