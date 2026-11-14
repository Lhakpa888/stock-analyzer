package com.lhakpa.stock_analyzer11102026.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

class ScanPropertiesBindingTest {

    @Configuration
    @EnableConfigurationProperties(ScanProperties.class)
    static class Cfg { }

    final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Cfg.class);

    @Test
    void defaultsKeepTheTwentyToFiftyBand() {
        runner.run(ctx -> {
            ScanProperties p = ctx.getBean(ScanProperties.class);
            assertThat(p.getMinPrice()).isEqualTo(20.0);
            assertThat(p.getMaxPrice()).isEqualTo(50.0);
            assertThat(p.isPriceFilterEnabled()).isTrue();
            assertThat(p.priceInRange(60.0)).isFalse();
        });
    }

    @Test
    void customBandIsBound() {
        runner.withPropertyValues("app.scan.min-price=5", "app.scan.max-price=500").run(ctx -> {
            ScanProperties p = ctx.getBean(ScanProperties.class);
            assertThat(p.priceInRange(300.0)).isTrue();
            assertThat(p.priceInRange(4.0)).isFalse();
        });
    }

    @Test
    void disablingThePriceFilterAdmitsAllPrices() {
        runner.withPropertyValues("app.scan.price-filter-enabled=false").run(ctx -> {
            ScanProperties p = ctx.getBean(ScanProperties.class);
            assertThat(p.effectiveMinPrice()).isNull();
            assertThat(p.effectiveMaxPrice()).isNull();
            assertThat(p.priceInRange(1.0)).isTrue();
            assertThat(p.priceInRange(5_000.0)).isTrue();
        });
    }
}
