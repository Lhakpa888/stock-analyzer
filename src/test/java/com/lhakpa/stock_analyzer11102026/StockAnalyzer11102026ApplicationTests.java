package com.lhakpa.stock_analyzer11102026;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(properties = {"app.data.mode=demo", "app.scan.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:ctx;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("test")
class StockAnalyzer11102026ApplicationTests {

    @Test
    void contextLoads() {
    }

}
