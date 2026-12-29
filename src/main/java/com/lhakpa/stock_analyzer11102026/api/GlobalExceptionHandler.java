package com.lhakpa.stock_analyzer11102026.api;

import com.lhakpa.stock_analyzer11102026.application.InsufficientDataException;
import com.lhakpa.stock_analyzer11102026.application.InvalidTickerException;
import com.lhakpa.stock_analyzer11102026.provider.ProviderUnavailableException;
import com.lhakpa.stock_analyzer11102026.provider.TickerNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps domain errors to RFC 9457 problem details. */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(InvalidTickerException.class)
    ProblemDetail invalidTicker(InvalidTickerException e) {
        return problem(HttpStatus.BAD_REQUEST, "Invalid ticker", e.getMessage());
    }

    @ExceptionHandler(AnalysisController.BadRequestException.class)
    ProblemDetail badRequest(AnalysisController.BadRequestException e) {
        return problem(HttpStatus.BAD_REQUEST, "Invalid request", e.getMessage());
    }

    @ExceptionHandler(TickerNotFoundException.class)
    ProblemDetail notFound(TickerNotFoundException e) {
        return problem(HttpStatus.NOT_FOUND, "Ticker not found", e.getMessage());
    }

    @ExceptionHandler(NotFoundException.class)
    ProblemDetail resourceNotFound(NotFoundException e) {
        return problem(HttpStatus.NOT_FOUND, "Not found", e.getMessage());
    }

    @ExceptionHandler(InsufficientDataException.class)
    ProblemDetail insufficient(InsufficientDataException e) {
        return problem(HttpStatus.UNPROCESSABLE_CONTENT, "Insufficient data", e.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail illegalArgument(IllegalArgumentException e) {
        return problem(HttpStatus.BAD_REQUEST, "Invalid request", e.getMessage());
    }

    @ExceptionHandler(com.lhakpa.stock_analyzer11102026.application.ScanService.ScanInProgressException.class)
    ProblemDetail scanInProgress(com.lhakpa.stock_analyzer11102026.application.ScanService.ScanInProgressException e) {
        return problem(HttpStatus.CONFLICT, "Scan already running", e.getMessage());
    }

    @ExceptionHandler(com.lhakpa.stock_analyzer11102026.trading.TradingService.TradeRefusedException.class)
    ProblemDetail tradeRefused(com.lhakpa.stock_analyzer11102026.trading.TradingService.TradeRefusedException e) {
        return problem(HttpStatus.CONFLICT, "Order not allowed", e.getMessage());
    }

    @ExceptionHandler(com.lhakpa.stock_analyzer11102026.trading.TradingAccessGuard.TradingAccessException.class)
    ProblemDetail tradingAccess(com.lhakpa.stock_analyzer11102026.trading.TradingAccessGuard.TradingAccessException e) {
        return problem(HttpStatus.FORBIDDEN, "Trading request refused", e.getMessage());
    }

    @ExceptionHandler(ProviderUnavailableException.class)
    ProblemDetail unavailable(ProviderUnavailableException e) {
        log.warn("provider unavailable: {}", e.getMessage());
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "Data provider unavailable", e.getMessage());
    }

    private static ProblemDetail problem(HttpStatus status, String title, String detail) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setTitle(title);
        return pd;
    }
}
