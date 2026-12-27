package com.lhakpa.stock_analyzer11102026.api;

import com.lhakpa.stock_analyzer11102026.application.scoreboard.PickScoreboard;
import com.lhakpa.stock_analyzer11102026.application.scoreboard.ScoreboardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Scoreboard", description = "How past Radar picks did against the benchmark")
public class ScoreboardController {

    private final ScoreboardService service;

    public ScoreboardController(ScoreboardService service) {
        this.service = service;
    }

    @GetMapping("/scoreboard")
    @Operation(summary = "5, 20 and 60-session results of past LIVE Radar picks vs the benchmark, before costs")
    public PickScoreboard.Report scoreboard() {
        return service.scoreboard();
    }
}
