package com.lhakpa.stock_analyzer11102026.config;

import com.lhakpa.stock_analyzer11102026.paper.PaperTradingService;
import com.lhakpa.stock_analyzer11102026.watchlist.WatchlistService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class AfterIngestionStepsTest {

    @Test
    void eachPriceDownloadRunsTheWatchlistCheckAndThePaperExitRules() {
        WatchlistService watchlist = mock(WatchlistService.class);
        PaperTradingService paper = mock(PaperTradingService.class);

        List<Runnable> steps = AppConfig.afterIngestion(watchlist, paper);
        steps.forEach(Runnable::run);

        assertThat(steps).hasSize(2);
        verify(watchlist).check();
        verify(paper).refresh();
    }
}
