package com.lhakpa.stock_analyzer11102026.analysis.technical;

import com.lhakpa.stock_analyzer11102026.analysis.scoring.ComponentScore;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoreBuilder;
import com.lhakpa.stock_analyzer11102026.analysis.scoring.ScoringProperties;

import static java.lang.String.format;

/**
 * Technical Setup Score (0–100), kept separate from the CAN SLIM score.
 * Trend 25, long-MA slope 10, RSI 10, MACD 10, 52-week position 15, setup pattern 25, volatility 5.
 */
public class TechnicalSetupScorer {

    private final ScoringProperties props;

    public TechnicalSetupScorer(ScoringProperties props) {
        this.props = props;
    }

    public ComponentScore score(TechnicalSnapshot s) {
        ScoreBuilder b = new ScoreBuilder("TECH", "Technical Setup", 100, 100);
        if (!s.hasLongTermData()) {
            b.missing("Long-term moving average (" + s.timeframe().maLong() + " bars) and its slope");
            b.missing("Trend alignment");
            b.missing("Setup pattern");
            return b.build();
        }
        b.available();
        double close = s.lastClose();
        if (close > s.smaMid()) {
            b.award(10, format("Close %.2f above %d-bar SMA %.2f", close, s.timeframe().maMid(), s.smaMid()));
        }
        if (s.smaMid() > s.smaLong()) {
            b.award(10, format("%d-bar SMA above %d-bar SMA", s.timeframe().maMid(), s.timeframe().maLong()));
        }
        if (close > s.smaLong()) {
            b.award(5, format("Close above %d-bar SMA %.2f", s.timeframe().maLong(), s.smaLong()));
        }
        if (s.smaLongRising()) {
            b.award(10, format("%d-bar SMA is rising", s.timeframe().maLong()));
        }

        if (s.rsi14() == null) {
            b.missing("RSI(14)");
        } else {
            b.available();
            double r = s.rsi14();
            if (r >= 50 && r <= 70) {
                b.award(10, format("RSI(14) %.1f in constructive 50–70 range", r));
            } else if ((r >= 40 && r < 50) || (r > 70 && r <= 80)) {
                b.award(5, format("RSI(14) %.1f near constructive range", r));
            } else {
                b.warn(format("RSI(14) %.1f is %s", r, r > 80 ? "overbought" : "weak"));
            }
        }

        if (s.macdHistogram() == null) {
            b.missing("MACD(12,26,9)");
        } else {
            b.available();
            if (s.macdHistogram() > 0) {
                b.award(10, format("MACD %.3f above signal %.3f", s.macd(), s.macdSignal()));
            }
        }

        if (s.high52w() == null) {
            b.missing("52-week high/low");
        } else {
            b.available();
            if (s.pctBelowHigh52w() <= 25) {
                b.award(10, format("%.1f%% below 52-week high %.2f", s.pctBelowHigh52w(), s.high52w()));
            }
            if (s.pctAboveLow52w() >= 30) {
                b.award(5, format("%.1f%% above 52-week low %.2f", s.pctAboveLow52w(), s.low52w()));
            }
        }

        switch (s.pattern()) {
            case BREAKOUT_CONFIRMED -> b.award(25, format("Confirmed breakout above pivot %.2f on %.2fx volume",
                    s.pivot(), s.relativeVolume()));
            case PULLBACK_TO_SUPPORT -> b.award(18, "Pullback to rising moving-average support");
            case NEAR_PIVOT -> b.award(10, format("Within 5%% of pivot %.2f", s.pivot()));
            case BREAKOUT_UNCONFIRMED -> b.warn(format("Breakout above %.2f lacks volume confirmation (%.2fx < %.2fx)",
                    s.pivot(), s.relativeVolume(), props.getBreakoutRvol()));
            default -> b.warn("No identifiable setup pattern");
        }

        if (s.atrPct() != null) {
            b.available();
            if (s.atrPct() <= 4) {
                b.award(5, format("ATR %.2f%% of price indicates manageable volatility", s.atrPct()));
            } else {
                b.warn(format("High volatility: ATR is %.2f%% of price", s.atrPct()));
            }
        } else {
            b.missing("ATR(14)");
        }
        return b.build();
    }
}
