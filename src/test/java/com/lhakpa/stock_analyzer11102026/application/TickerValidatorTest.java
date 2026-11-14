package com.lhakpa.stock_analyzer11102026.application;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TickerValidatorTest {

    @ParameterizedTest
    @ValueSource(strings = {"AAPL", "msft", " goog ", "BRK.B", "BF-B", "F"})
    void acceptsAndNormalizesValidTickers(String t) {
        assertThat(TickerValidator.normalize(t)).matches("[A-Z.\\-]+");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "TOOLONG", "AA PL", "AAPL;DROP", "../etc", "12345", "A.BCD"})
    void rejectsInvalidTickers(String t) {
        assertThatThrownBy(() -> TickerValidator.normalize(t)).isInstanceOf(InvalidTickerException.class);
    }

    @org.junit.jupiter.api.Test
    void rejectsNull() {
        assertThatThrownBy(() -> TickerValidator.normalize(null)).isInstanceOf(InvalidTickerException.class);
    }
}
