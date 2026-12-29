package com.lhakpa.stock_analyzer11102026.trading;

import com.lhakpa.stock_analyzer11102026.application.TickerValidator;
import com.lhakpa.stock_analyzer11102026.config.DataProperties;
import com.lhakpa.stock_analyzer11102026.provider.ProviderUnavailableException;
import com.lhakpa.stock_analyzer11102026.trading.AlpacaTradingClient.Account;
import com.lhakpa.stock_analyzer11102026.trading.AlpacaTradingClient.MarketClock;
import com.lhakpa.stock_analyzer11102026.trading.AlpacaTradingClient.Order;
import com.lhakpa.stock_analyzer11102026.trading.AlpacaTradingClient.Position;
import com.lhakpa.stock_analyzer11102026.trading.AlpacaTradingClient.Quote;
import com.lhakpa.stock_analyzer11102026.trading.TradeOrder.Kind;
import com.lhakpa.stock_analyzer11102026.trading.TradeOrder.Status;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Buying and selling at Alpaca. Every order starts as a saved review and is sent only by {@link #submit}, which the
 * Trade tab calls when the user clicks Place order. Nothing else in the app may call this class.
 */
public class TradingService {

    /** The order is not allowed right now; the message tells the user why. */
    public static class TradeRefusedException extends RuntimeException {
        public TradeRefusedException(String message) {
            super(message);
        }
    }

    public record ReviewRequest(Kind kind, String symbol, BigDecimal shares, BigDecimal limitPrice,
                                BigDecimal stopPrice) {
    }

    /** The last trade. The free IEX feed sees only part of the market, so the feed is always shown with it. */
    public record QuoteView(BigDecimal price, Instant time, String feed) {
    }

    /**
     * What the user confirms. {@code keptShares}: shares a sell leaves behind. {@code estimatedLoss}: if the stop sells
     * at its price, for the shares it covers; null when no stop remains. {@code expiresOn}: when Alpaca cancels an
     * unfilled buy, and the stop.
     */
    public record Review(long id, TradingMode mode, Kind kind, String symbol, long shares, BigDecimal price,
                         BigDecimal total, BigDecimal stopPrice, long keptShares, BigDecimal estimatedLoss,
                         QuoteView quote, LocalDate expiresOn, List<String> warnings) {
    }

    /** {@code problems}: buys that could not be cancelled, and bought shares left without a stop. */
    public record CancelResult(int cancelled, List<String> problems) {
    }

    public record StopView(BigDecimal shares, BigDecimal stopPrice, Instant expiresAt) {
    }

    /** {@code suggestedStop}: the stop price of the buy that is still filling, when there is one. */
    public record PositionView(String symbol, BigDecimal shares, long sellableShares, BigDecimal avgEntryPrice,
                               BigDecimal currentPrice, BigDecimal marketValue, BigDecimal unrealizedPnl,
                               List<StopView> stops, long unprotectedShares, BigDecimal suggestedStop) {
    }

    public record OrderView(String id, String symbol, String side, String type, String status, BigDecimal shares,
                            BigDecimal filledShares, BigDecimal filledAvgPrice, BigDecimal limitPrice,
                            BigDecimal stopPrice, Instant submittedAt, Instant expiresAt) {
    }

    /** {@code offReason} set: trading is off and everything after {@code maxOrderUsd} is empty. */
    public record Overview(TradingMode mode, String offReason, BigDecimal maxOrderUsd, Boolean marketOpen,
                           Instant nextOpen, BigDecimal cash, BigDecimal availableCash, List<PositionView> positions,
                           List<OrderView> openOrders, List<OrderView> history, List<TradeOrder> problems) {
    }

    private static final Logger log = LoggerFactory.getLogger(TradingService.class);

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration POLL = Duration.ofMillis(500);
    static final Duration REVIEW_VALID = Duration.ofMinutes(10);
    /** How long after an unclear answer "no such order" from Alpaca is taken as final. */
    static final Duration UNKNOWN_FINAL = Duration.ofMinutes(2);
    private static final Duration OLD_QUOTE = Duration.ofMinutes(5);
    /** Alpaca cancels good-till-cancelled orders this many days after they are placed. */
    private static final int GTC_DAYS = 90;
    private static final BigDecimal CENT = new BigDecimal("0.01");
    private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");

    private final String offReason;
    private final TradingProperties settings;
    private final AlpacaTradingClient client;
    private final TradeOrderStore store;
    private final Clock clock;
    private final OrderDesk desk;
    private final SellFlow sells;
    private final ProtectFlow protection;

    /** @param offReason why trading is off, or null when it is on */
    TradingService(String offReason, TradingProperties settings, AlpacaTradingClient client, TradeOrderStore store,
                   Clock clock, Duration poll) {
        this.offReason = offReason;
        this.settings = settings;
        this.client = client;
        this.store = store;
        this.clock = clock;
        this.desk = new OrderDesk(settings, client, store, clock, poll);
        this.sells = new SellFlow(client, store, desk);
        this.protection = new ProtectFlow(client, store, desk);
    }

    /** The service for the configured mode. While trading is off it has no connection to Alpaca at all. */
    public static TradingService create(TradingProperties settings, DataProperties data, String serverAddress,
                                        JdbcTemplate jdbc, Clock clock) {
        TradeOrderStore store = new TradeOrderStore(jdbc);
        store.markInterrupted(clock.instant());
        String offReason = settings.offReason(data, serverAddress);
        AlpacaTradingClient client = offReason != null ? null : AlpacaTradingClient.forMode(settings, data,
                AlpacaTradingClient.http(CONNECT_TIMEOUT, READ_TIMEOUT));
        return new TradingService(offReason, settings, client, store, clock, POLL);
    }

    // ── review ───────────────────────────────────────────────────────────────

    public Review review(ReviewRequest r) {
        requireOn();
        String symbol = TickerValidator.normalize(r.symbol());
        if (r.kind() == null) {
            throw new IllegalArgumentException("Choose BUY, SELL or STOP.");
        }
        return switch (r.kind()) {
            case BUY -> reviewBuy(symbol, r);
            case SELL -> reviewSell(symbol, r);
            case STOP -> reviewStop(symbol, r);
        };
    }

    private Review reviewBuy(String symbol, ReviewRequest r) {
        long shares = wholeShares(r.shares());
        BigDecimal limit = price(r.limitPrice(), "Limit price");
        BigDecimal stop = price(r.stopPrice(), "Stop price");
        if (stop.compareTo(limit.subtract(CENT)) > 0) {
            throw new IllegalArgumentException("The stop must be at least $0.01 below the limit price.");
        }
        if (!client.isTradableStock(symbol)) {
            throw new TradeRefusedException("Alpaca does not offer " + symbol + " as a tradable stock.");
        }
        BigDecimal total = limit.multiply(BigDecimal.valueOf(shares));
        String refusal = buyRefusal(symbol, total, 0);
        if (refusal != null) {
            throw new TradeRefusedException(refusal);
        }
        QuoteView quote = quote(symbol);
        TradeOrder o = store.insert(settings.getMode(), Kind.BUY, symbol, shares, limit, stop, clock.instant());
        return new Review(o.id(), o.mode(), o.kind(), symbol, shares, limit, total, stop, 0,
                lossAtStop(limit, stop, shares), quote, stopExpiry(), buyWarnings(symbol, limit, stop, quote));
    }

    private Review reviewSell(String symbol, ReviewRequest r) {
        long shares = wholeShares(r.shares());
        Holding h = desk.holding(symbol);
        String refusal = sells.refusal(h, shares, settings.getMode(), 0);
        if (refusal != null) {
            throw new TradeRefusedException(refusal);
        }
        QuoteView quote = quote(symbol);
        BigDecimal price = lastPrice(quote, h);
        BigDecimal stop = h.stopPrice();
        long kept = h.shares() - shares;
        boolean stopStays = kept > 0 && stop != null;
        TradeOrder o = store.insert(settings.getMode(), Kind.SELL, symbol, shares, price, stop, clock.instant());
        return new Review(o.id(), o.mode(), o.kind(), symbol, shares, price,
                price == null ? null : price.multiply(BigDecimal.valueOf(shares)), stop, kept,
                stopStays ? lossAtStop(price, stop, kept) : null, quote, stopStays ? stopExpiry() : null,
                sellWarnings(h, kept, quote));
    }

    private Review reviewStop(String symbol, ReviewRequest r) {
        BigDecimal stop = price(r.stopPrice(), "Stop price");
        Holding h = desk.holding(symbol);
        if (h.shares() == 0) {
            throw new TradeRefusedException("You do not hold any whole shares of " + symbol + ".");
        }
        long shares = h.unprotectedShares();
        if (shares == 0) {
            throw new TradeRefusedException("Every share of " + symbol + " already has a stop.");
        }
        QuoteView quote = quote(symbol);
        BigDecimal last = lastPrice(quote, h);
        if (last != null && stop.compareTo(last) >= 0) {
            throw new TradeRefusedException("The stop must be below the last price (" + usd(last)
                    + "), or the shares would be sold right away.");
        }
        List<String> warnings = new ArrayList<>(quoteWarnings(quote, client.clock().open()));
        if (!h.partlyFilledBuys().isEmpty()) {
            warnings.add("The rest of your partly filled buy is cancelled first.");
        }
        TradeOrder o = store.insert(settings.getMode(), Kind.STOP, symbol, shares, null, stop, clock.instant());
        return new Review(o.id(), o.mode(), o.kind(), symbol, shares, null, null, stop, 0,
                lossAtStop(last, stop, shares), quote, stopExpiry(), List.copyOf(warnings));
    }

    private List<String> sellWarnings(Holding h, long kept, QuoteView quote) {
        List<String> out = new ArrayList<>(quoteWarnings(quote, true));
        if (h.stops().size() > 1) {
            out.add("Your " + h.stops().size() + " stops are cancelled first.");
        }
        if (kept > 0 && h.stops().stream().anyMatch(s -> s.stopPrice().compareTo(h.stopPrice()) != 0)) {
            out.add("The " + kept + " shares you keep get one stop at " + usd(h.stopPrice())
                    + ", the highest of your stop prices.");
        }
        if (!h.buysInTheWay().isEmpty()) {
            out.add("Your open buy for " + h.symbol() + " is cancelled first, because it would get in the way of this sell.");
        } else if (!h.buys().isEmpty()) {
            out.add("Your open buy for " + h.symbol() + " stays open. If it fills, you will hold shares again.");
        }
        if (kept > 0 && h.stopPrice() == null) {
            out.add("The " + kept + " shares you keep have no stop. Add one after this sell.");
        }
        return List.copyOf(out);
    }

    private List<String> buyWarnings(String symbol, BigDecimal limit, BigDecimal stop, QuoteView quote) {
        List<String> out = new ArrayList<>();
        boolean open = client.clock().open();
        if (!open) {
            out.add("The market is closed. Alpaca holds the buy until it opens, and the price can be very different then.");
        }
        out.addAll(quoteWarnings(quote, open));
        if (quote != null && limit.compareTo(quote.price()) > 0) {
            out.add("Your limit is above the last price, so this can fill right away. It does not wait for the price "
                    + "to rise to your limit.");
        }
        if (quote != null && stop.compareTo(quote.price()) >= 0) {
            out.add("Your stop is not below the last price, so the shares could be sold right after you buy them.");
        }
        if (openBuys(client.openOrders()).stream().anyMatch(b -> symbol.equals(b.symbol()))) {
            out.add("You already have an open buy order for " + symbol + ". This would be another one.");
        }
        return List.copyOf(out);
    }

    // ── place ────────────────────────────────────────────────────────────────

    /** Places a reviewed order. A second click waits here and then finds the review already used. */
    public synchronized TradeOrder submit(long id) {
        requireOn();
        TradeOrder o = find(id);
        if (o.mode() != settings.getMode()) {
            throw new TradeRefusedException("This order was reviewed in " + o.mode() + " mode, but the app is now in "
                    + settings.getMode() + " mode. Review the order again.");
        }
        if (o.status() != Status.REVIEWED) {
            throw new TradeRefusedException("This order was already placed or closed. Look for it in your orders.");
        }
        if (o.createdAt().plus(REVIEW_VALID).isBefore(clock.instant())) {
            throw new TradeRefusedException("This review is more than " + REVIEW_VALID.toMinutes()
                    + " minutes old. Review the order again.");
        }
        if (!store.claim(id, clock.instant())) {
            throw new TradeRefusedException("This order was already placed. Look for it in your orders.");
        }
        try {
            return switch (o.kind()) {
                case BUY -> buy(o);
                case SELL -> sells.place(o);
                case STOP -> protection.place(o);
            };
        } catch (ProviderUnavailableException e) {
            // thrown only by the checks before sending
            return desk.finish(o, Status.NOT_SENT, "Nothing was sent: " + e.getMessage());
        } catch (RuntimeException e) {
            log.error("placing order {} failed unexpectedly", id, e);
            return desk.finish(o, Status.UNKNOWN, "Something went wrong in the app while placing this order.");
        }
    }

    private TradeOrder buy(TradeOrder o) {
        String refusal = buyRefusal(o.symbol(), o.price().multiply(BigDecimal.valueOf(o.shares())), o.id());
        return refusal == null ? desk.sendBuy(o) : desk.finish(o, Status.NOT_SENT, refusal);
    }

    /** Asks Alpaca again about an order whose outcome was unclear. Never sends that order again. */
    public synchronized TradeOrder check(long id) {
        requireOn();
        TradeOrder o = find(id);
        if ((o.status() != Status.UNKNOWN && o.status() != Status.SUBMITTING) || o.mode() != settings.getMode()) {
            return o;
        }
        Optional<Order> found = client.findByClientId(o.clientOrderId());
        if (found.isPresent()) {
            TradeOrder accepted = desk.accepted(o, found.get());
            return switch (o.kind()) {
                case BUY -> accepted;
                case SELL -> sells.settle(accepted, "");
                case STOP -> desk.confirmStop(accepted);
            };
        }
        if (clock.instant().isBefore(o.updatedAt().plus(UNKNOWN_FINAL))) {
            return o;
        }
        return desk.finish(o, Status.NOT_SENT, "Alpaca has no record of this order, so it was not placed."
                + (o.kind() == Kind.SELL ? sells.restoreStop(o, o.shares()) : ""));
    }

    /** Cancels every unfilled buy, one at a time, and never a protective stop. */
    public synchronized CancelResult cancelUnfilledBuys() {
        requireOn();
        return protection.cancelUnfilledBuys();
    }

    // ── what the Trade tab shows ─────────────────────────────────────────────

    /** Reads only: looking at the tab never places, cancels or repairs anything. */
    public Overview overview() {
        TradingMode mode = settings.getMode();
        if (offReason != null) {
            return new Overview(mode, offReason, settings.getMaxOrderUsd(), null, null, null, null, List.of(), List.of(),
                    List.of(), List.of());
        }
        Account account = client.account();
        MarketClock market = client.clock();
        List<Order> open = client.openOrders();
        List<PositionView> positions = client.positions().stream()
                .map(p -> positionView(p, Holding.of(p.symbol(), p, open))).toList();
        return new Overview(mode, null, settings.getMaxOrderUsd(), market.open(), market.nextOpen(), account.cash(),
                availableCash(account, open, unresolvedBuys(0)), positions, orderViews(open),
                orderViews(client.recentOrders()), store.problems(mode));
    }

    private static PositionView positionView(Position p, Holding h) {
        return new PositionView(p.symbol(), p.qty(), h.shares(), p.avgEntryPrice(), p.currentPrice(), p.marketValue(),
                p.unrealizedPnl(), h.stops().stream().map(s -> new StopView(Holding.unfilled(s), s.stopPrice(),
                s.expiresAt())).toList(), h.unprotectedShares(), h.stopPrice());
    }

    private static List<OrderView> orderViews(List<Order> orders) {
        return Holding.withLegs(orders).stream().map(o -> new OrderView(o.id(), o.symbol(), o.side(), o.type(),
                o.status(), o.qty(), o.filledQty(), o.filledAvgPrice(), o.limitPrice(), o.stopPrice(), o.submittedAt(),
                o.expiresAt())).toList();
    }

    // ── rules ────────────────────────────────────────────────────────────────

    /** Why this buy is not allowed, or null. Checked at review and again when the order is placed. */
    private String buyRefusal(String symbol, BigDecimal total, long orderId) {
        if (total.compareTo(settings.getMaxOrderUsd()) > 0) {
            return "This buy costs " + usd(total) + ", above your limit of $" + settings.getMaxOrderUsd().toPlainString()
                    + " per order (MAX_ORDER_USD).";
        }
        List<TradeOrder> unresolvedBuys = unresolvedBuys(orderId);
        if (unresolvedBuys.stream().anyMatch(o -> o.symbol().equals(symbol))) {
            return "An earlier buy of " + symbol + " is not confirmed yet. Click Check again on it before buying more.";
        }
        BigDecimal available = availableCash(client.account(), client.openOrders(), unresolvedBuys);
        if (total.compareTo(available) > 0) {
            return "This buy costs " + usd(total) + ", but you have " + usd(available)
                    + " of cash available. Margin is not used.";
        }
        return null;
    }

    private List<TradeOrder> unresolvedBuys(long exceptId) {
        return store.unresolved(settings.getMode(), exceptId).stream().filter(o -> o.kind() == Kind.BUY).toList();
    }

    /** Cash, never margin, minus what open and unconfirmed buys may still spend. */
    static BigDecimal availableCash(Account account, List<Order> openOrders, List<TradeOrder> unresolvedBuys) {
        BigDecimal left = account.cash();
        for (Order b : openBuys(openOrders)) {
            BigDecimal price = b.limitPrice() != null ? b.limitPrice() : b.stopPrice();
            if (price != null) {
                left = left.subtract(price.multiply(b.qty().subtract(b.filledQty())));
            }
        }
        for (TradeOrder o : unresolvedBuys) {
            left = left.subtract(o.price().multiply(BigDecimal.valueOf(o.shares())));
        }
        return left.min(account.nonMarginableBuyingPower()).max(BigDecimal.ZERO);
    }

    static List<Order> openBuys(List<Order> openOrders) {
        return openOrders.stream().filter(o -> "buy".equals(o.side())).toList();
    }

    private LocalDate stopExpiry() {
        return LocalDate.ofInstant(clock.instant(), NEW_YORK).plusDays(GTC_DAYS);
    }

    private static BigDecimal lossAtStop(BigDecimal from, BigDecimal stop, long shares) {
        return from == null ? null : from.subtract(stop).multiply(BigDecimal.valueOf(shares));
    }

    private static BigDecimal lastPrice(QuoteView quote, Holding h) {
        return quote != null ? quote.price() : h.position().currentPrice();
    }

    private QuoteView quote(String symbol) {
        Optional<Quote> q = client.quote(symbol);
        return q.map(v -> new QuoteView(v.price(), v.time(), client.feed())).orElse(null);
    }

    private List<String> quoteWarnings(QuoteView quote, boolean marketOpen) {
        if (quote == null) {
            return List.of("Alpaca has no recent price for this stock.");
        }
        Duration age = Duration.between(quote.time(), clock.instant());
        return marketOpen && age.compareTo(OLD_QUOTE) > 0
                ? List.of("The last price is " + age.toMinutes() + " minutes old.") : List.of();
    }

    private void requireOn() {
        if (offReason != null) {
            throw new TradeRefusedException(offReason);
        }
    }

    private TradeOrder find(long id) {
        return store.find(id).orElseThrow(() -> new TradeRefusedException("There is no reviewed order " + id + "."));
    }

    private static long wholeShares(BigDecimal shares) {
        if (shares == null || shares.signum() <= 0 || shares.stripTrailingZeros().scale() > 0) {
            throw new IllegalArgumentException("Enter a whole number of shares, 1 or more.");
        }
        return shares.longValueExact();
    }

    /** Alpaca allows cents from $1.00 up, and four decimals below that. */
    private static BigDecimal price(BigDecimal v, String name) {
        if (v == null || v.signum() <= 0) {
            throw new IllegalArgumentException(name + " must be more than 0.");
        }
        int decimals = v.compareTo(BigDecimal.ONE) >= 0 ? 2 : 4;
        if (v.stripTrailingZeros().scale() > decimals) {
            throw new IllegalArgumentException(name + " can have at most " + decimals + " decimals.");
        }
        return v;
    }

    static String usd(BigDecimal v) {
        return "$" + v.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
