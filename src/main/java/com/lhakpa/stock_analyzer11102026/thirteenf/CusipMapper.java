package com.lhakpa.stock_analyzer11102026.thirteenf;

import java.util.List;
import java.util.Map;

/** Maps CUSIPs to US-listed tickers (OpenFIGI in production; fakes in tests). */
public interface CusipMapper {

    /** {@code ticker} is null when no US listing was found — reported as unmapped, never guessed. */
    record Mapping(String cusip, String ticker, String name, String exchCode, String securityType) { }

    /** One entry per requested CUSIP. */
    Map<String, Mapping> map(List<String> cusips);
}
