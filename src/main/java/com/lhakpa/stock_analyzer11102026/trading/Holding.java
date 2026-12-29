package com.lhakpa.stock_analyzer11102026.trading;

import com.lhakpa.stock_analyzer11102026.trading.AlpacaTradingClient.Order;
import com.lhakpa.stock_analyzer11102026.trading.AlpacaTradingClient.Position;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

/** One stock as Alpaca has it right now: the shares held and every open order on it. */
record Holding(String symbol, Position position, List<Order> orders) {

    private static final Set<String> PROTECTIVE = Set.of("stop", "stop_limit", "trailing_stop");
    /** A "held" stop still waits for its buy to fill completely, and a "pending_cancel" one is on its way out. */
    private static final Set<String> NOT_WORKING = Set.of("held", "pending_cancel");

    private static final Set<String> WITH_OWN_STOP = Set.of("oto", "bracket");

    /** @param position null when nothing is held */
    static Holding of(String symbol, Position position, List<Order> openOrders) {
        return new Holding(symbol, position, openOrders.stream().filter(o -> symbol.equals(o.symbol())).toList());
    }

    static List<Order> withLegs(List<Order> orders) {
        return orders.stream().flatMap(o -> Stream.concat(Stream.of(o), o.legs().stream())).toList();
    }

    /** Whole shares held; 0 for a short position or anything that is not a stock. */
    long shares() {
        return position == null || !"us_equity".equals(position.assetClass()) ? 0 : whole(position.qty());
    }

    static long whole(BigDecimal qty) {
        return Math.max(0, qty.setScale(0, RoundingMode.DOWN).longValueExact());
    }

    /** Working stop-loss orders. */
    List<Order> stops() {
        return sells().filter(o -> "stop".equals(o.type()) && !NOT_WORKING.contains(o.status())).toList();
    }

    /** Any other sell order. It holds shares that this app must not take from under it. */
    List<Order> otherSells() {
        return sells().filter(o -> !"held".equals(o.status()) && !stops().contains(o)).toList();
    }

    long unprotectedShares() {
        BigDecimal covered = sells().filter(o -> PROTECTIVE.contains(o.type()) && !NOT_WORKING.contains(o.status()))
                .map(Holding::unfilled).reduce(BigDecimal.ZERO, BigDecimal::add);
        return Math.max(0, shares() - whole(covered));
    }

    List<Order> buys() {
        return orders.stream().filter(o -> "buy".equals(o.side())).toList();
    }

    List<Order> partlyFilledBuys() {
        return buys().stream().filter(o -> o.filledQty().signum() > 0).toList();
    }

    /**
     * Open buys to cancel before selling. A plain buy makes Alpaca refuse the sell as a wash trade. A partly filled
     * buy would later start a stop for shares that are already sold. An unfilled buy with its own stop does neither.
     */
    List<Order> buysInTheWay() {
        return buys().stream().filter(o -> o.filledQty().signum() > 0
                || !WITH_OWN_STOP.contains(o.orderClass() == null ? "" : o.orderClass())).toList();
    }

    /**
     * The highest stop price on these shares, or null. A stop still waiting for a partly filled buy counts only while
     * it is below the current price; otherwise it could replace a working stop and then be refused or sell at once.
     */
    BigDecimal stopPrice() {
        Stream<BigDecimal> waiting = partlyFilledBuys().stream().flatMap(b -> b.legs().stream()).map(Order::stopPrice)
                .filter(Objects::nonNull).filter(this::belowPrice);
        return Stream.concat(stops().stream().map(Order::stopPrice).filter(Objects::nonNull), waiting)
                .max(BigDecimal::compareTo).orElse(null);
    }

    boolean belowPrice(BigDecimal stop) {
        BigDecimal now = position == null ? null : position.currentPrice();
        return now == null || stop.compareTo(now) < 0;
    }

    static BigDecimal unfilled(Order o) {
        return o.qty().subtract(o.filledQty());
    }

    private Stream<Order> sells() {
        return withLegs(orders).stream().filter(o -> "sell".equals(o.side()));
    }
}
