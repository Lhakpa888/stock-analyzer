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
    void defaultsScanEveryPrice() {
        runner.run(ctx -> {
            ScanProperties p = ctx.getBean(ScanProperties.class);
            assertThat(p.isPriceFilterEnabled()).isFalse();
            assertThat(p.effectiveMinPrice()).isNull();
            assertThat(p.effectiveMaxPrice()).isNull();
            assertThat(p.priceInRange(10.0)).isTrue();
            assertThat(p.priceInRange(500.0)).isTrue();
        });
    }

    @Test
    void applicationPropertiesDefaultScansEveryPrice() {
        runner.withInitializer(new org.springframework.boot.test.context.ConfigDataApplicationContextInitializer())
                .run(ctx -> {
                    ScanProperties p = ctx.getBean(ScanProperties.class);
                    assertThat(p.isPriceFilterEnabled()).isFalse();
                    assertThat(p.getMinPrice()).isEqualTo(20.0);
                    assertThat(p.getMaxPrice()).isEqualTo(50.0);
                    assertThat(p.getUniverseMax()).isEqualTo(250);
                });
    }

    @Test
    void switchingTheFilterOnKeepsTheTwentyToFiftyBand() {
        runner.withPropertyValues("app.scan.price-filter-enabled=true").run(ctx -> {
            ScanProperties p = ctx.getBean(ScanProperties.class);
            assertThat(p.getMinPrice()).isEqualTo(20.0);
            assertThat(p.getMaxPrice()).isEqualTo(50.0);
            assertThat(p.priceInRange(10.0)).isFalse();
            assertThat(p.priceInRange(35.0)).isTrue();
            assertThat(p.priceInRange(60.0)).isFalse();
        });
    }

    @Test
    void customBandIsBound() {
        runner.withPropertyValues("app.scan.price-filter-enabled=true", "app.scan.min-price=5",
                "app.scan.max-price=500").run(ctx -> {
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
