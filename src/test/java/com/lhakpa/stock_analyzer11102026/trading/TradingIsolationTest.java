package com.lhakpa.stock_analyzer11102026.trading;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** The user clicks every order: no scan, schedule, price download or paper exit rule can reach the trading code. */
class TradingIsolationTest {

    static final Path MAIN = Path.of("src/main/java/com/lhakpa/stock_analyzer11102026");

    static List<Path> javaFiles(Path root) throws IOException {
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(p -> p.toString().endsWith(".java")).toList();
        }
    }

    @Test
    void onlyTheControllerTheErrorHandlerAndTheWiringKnowTheTradingPackage() throws IOException {
        List<String> users = javaFiles(MAIN).stream().filter(p -> !p.startsWith(MAIN.resolve("trading")))
                .filter(p -> read(p).contains("stock_analyzer11102026.trading"))
                .map(p -> p.getFileName().toString()).sorted().toList();
        assertThat(users).containsExactly("AppConfig.java", "GlobalExceptionHandler.java", "TradingController.java");
    }

    @Test
    void nothingInTheTradingPackageRunsByItself() throws IOException {
        for (Path p : javaFiles(MAIN.resolve("trading"))) {
            assertThat(read(p)).as(p.toString()).doesNotContain("@Scheduled", "@EventListener", "@PostConstruct",
                    "ExecutorService", "Executors.", "TaskScheduler", "new Thread", "Timer");
        }
    }

    @Test
    void theWiringHandsTheTradingServiceToNothingElse() {
        String config = read(MAIN.resolve("config/AppConfig.java"));
        // its own bean method is the only place that names it
        assertThat(config.split("tradingService", -1)).hasSize(2);
    }

    private static String read(Path p) {
        try {
            return Files.readString(p);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
