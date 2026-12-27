import { useEffect, useMemo, useRef, useState } from 'react';
import {
  createChart,
  CandlestickSeries,
  HistogramSeries,
  LineSeries,
  createSeriesMarkers,
  type IChartApi,
  type UTCTimestamp,
} from 'lightweight-charts';
import { api, type Candle, type CandleResponse } from '../api';

const toTime = (date: string) => Math.floor(new Date(date + 'T00:00:00Z').getTime() / 1000) as UTCTimestamp;

/** SMA over close, aligned to candle dates. */
function smaLine(candles: CandleResponse['candles'], n: number) {
  const out: { time: UTCTimestamp; value: number }[] = [];
  for (let i = n - 1; i < candles.length; i++) {
    let sum = 0;
    for (let j = i - n + 1; j <= i; j++) sum += candles[j].close;
    out.push({ time: toTime(candles[i].date), value: sum / n });
  }
  return out;
}

/** Saved bars (e.g. a Pick Report snapshot) to draw instead of fetching stored candles. */
export interface SavedChart {
  candles: Candle[];
  /** Moving averages aligned index-by-index with `candles`; computed from the candles when absent. */
  sma?: { short: (number | null)[]; mid: (number | null)[]; long: (number | null)[] };
  /** Labeled horizontal lines, e.g. entry, stop and targets. */
  priceLines?: { price: number; title: string; color: string }[];
}

const alignedLine = (candles: Candle[], values: (number | null)[]) =>
  candles.flatMap((c, i) => (values[i] == null ? [] : [{ time: toTime(c.date), value: values[i] as number }]));

/**
 * Interactive OHLCV chart: candles, volume, SMA20/50/200, S/R price lines, pattern markers.
 * With `saved` it draws those bars as given and never fetches (the Analyze tab passes only `ticker`).
 */
export default function CandleChart({ ticker, saved, title, summary }:
  { ticker: string; saved?: SavedChart; title?: string; summary?: string }) {
  const ref = useRef<HTMLDivElement>(null);
  const chartRef = useRef<IChartApi | null>(null);
  const [fetched, setData] = useState<CandleResponse | null>(null);
  const [fetchState, setState] = useState<'idle' | 'loading' | 'error' | 'empty'>('idle');
  const [selected, setSelected] = useState<string | null>(null);
  const savedData = useMemo<CandleResponse | null>(
    () => (saved ? { ticker, candles: saved.candles, analysis: null } : null), [saved, ticker]);
  const data = saved ? savedData : fetched;
  const state = saved ? (saved.candles.length ? 'idle' : 'empty') : fetchState;

  useEffect(() => {
    if (!ticker || saved) return;
    setState('loading');
    setData(null);
    api.candles(ticker)
      .then((d) => {
        const n = d?.candles?.length ?? 0;
        setData(d);
        setState(n ? 'idle' : 'empty');
      })
      .catch(() => setState('error'));
  }, [ticker, saved]);

  useEffect(() => {
    if (!ref.current || !data || data.candles.length === 0) return;
    const chart = createChart(ref.current, {
      height: 420,
      layout: {
        background: { color: 'transparent' },
        textColor: '#8b949e',
        attributionLogo: true, // required by the Lightweight Charts license
      },
      grid: { vertLines: { color: '#21262d' }, horzLines: { color: '#21262d' } },
      timeScale: { borderColor: '#30363d', timeVisible: false },
      rightPriceScale: { borderColor: '#30363d' },
    });
    chartRef.current = chart;

    const candleSeries = chart.addSeries(CandlestickSeries, {
      upColor: '#2ea043', downColor: '#f85149',
      wickUpColor: '#2ea043', wickDownColor: '#f85149', borderVisible: false,
    });
    candleSeries.setData(data.candles.map((c) => ({
      time: toTime(c.date), open: c.open, high: c.high, low: c.low, close: c.close,
    })));

    const vol = chart.addSeries(HistogramSeries, {
      priceFormat: { type: 'volume' }, priceScaleId: 'vol',
    });
    chart.priceScale('vol').applyOptions({ scaleMargins: { top: 0.8, bottom: 0 } });
    vol.setData(data.candles.map((c) => ({
      time: toTime(c.date), value: c.volume,
      color: c.close >= c.open ? 'rgba(46,160,67,0.4)' : 'rgba(248,81,73,0.4)',
    })));

    const sma = saved?.sma;
    const s20 = chart.addSeries(LineSeries, { color: '#58a6ff', lineWidth: 1, priceLineVisible: false });
    s20.setData(sma ? alignedLine(data.candles, sma.short) : smaLine(data.candles, 20));
    const s50 = chart.addSeries(LineSeries, { color: '#d29922', lineWidth: 1, priceLineVisible: false });
    s50.setData(sma ? alignedLine(data.candles, sma.mid) : smaLine(data.candles, 50));
    if (sma || data.candles.length >= 200) {
      const s200 = chart.addSeries(LineSeries, { color: '#a371f7', lineWidth: 1, priceLineVisible: false });
      s200.setData(sma ? alignedLine(data.candles, sma.long) : smaLine(data.candles, 200));
    }
    (saved?.priceLines ?? []).forEach((l) => candleSeries.createPriceLine({
      price: l.price, color: l.color, lineWidth: 1, lineStyle: 0, axisLabelVisible: true, title: l.title,
    }));

    // S/R zones as price lines — max 5 nearest to keep the chart readable
    const a = data.analysis;
    if (a) {
      const last = data.candles[data.candles.length - 1].close;
      a.levels
        .slice()
        .sort((x, y) => Math.abs(x.price - last) - Math.abs(y.price - last))
        .slice(0, 5)
        .forEach((l) => {
          candleSeries.createPriceLine({
            price: l.price,
            color: l.isResistance ? '#f85149' : '#2ea043',
            lineWidth: 1, lineStyle: 2, axisLabelVisible: true,
            title: `${l.isResistance ? 'R' : 'S'}×${l.touches}`,
          });
        });
      // pattern markers: bullish below bar, bearish above, neutral in-bar; fresh only to declutter
      const markers = a.patterns
        .filter((p) => p.fresh)
        .map((p) => ({
          time: toTime(p.date),
          position: (p.direction === 'BULLISH' ? 'belowBar' : p.direction === 'BEARISH' ? 'aboveBar' : 'inBar') as never,
          color: p.direction === 'BULLISH' ? '#2ea043' : p.direction === 'BEARISH' ? '#f85149' : '#8b949e',
          shape: (p.direction === 'BULLISH' ? 'arrowUp' : p.direction === 'BEARISH' ? 'arrowDown' : 'circle') as never,
          text: p.name.replace(/_/g, ' '),
        }));
      // breakout / pullback annotations — the "what happened" the user asked for
      if (a.breakout?.broken && a.breakout.date) {
        markers.push({
          time: toTime(a.breakout.date), position: 'belowBar' as never,
          color: '#3fb950', shape: 'arrowUp' as never,
          text: `B/O ${a.breakout.level.toFixed(2)}${a.breakout.confirmed ? '' : '?'}`,
        });
      }
      if (a.pullback?.present && a.pullback.date) {
        markers.push({
          time: toTime(a.pullback.date), position: 'belowBar' as never,
          color: '#58a6ff', shape: 'circle' as never,
          text: `PB ${a.pullback.levelKind ?? ''} ${a.pullback.nearLevel.toFixed(2)}`.trim(),
        });
      }
      markers.sort((x, y) => (x.time < y.time ? -1 : x.time > y.time ? 1 : 0));
      if (markers.length) {
        createSeriesMarkers(candleSeries, markers);
      }
    }
    chart.timeScale().fitContent();
    const ro = typeof ResizeObserver !== 'undefined'
      ? new ResizeObserver(() => {
          if (ref.current) chart.applyOptions({ width: ref.current.clientWidth });
        })
      : null;
    ro?.observe(ref.current);
    return () => { ro?.disconnect(); chart.remove(); chartRef.current = null; };
  }, [data, saved]);

  if (!ticker) return null;
  return (
    <div className="panel">
      <div className="section-row">
        <h3>{title ?? 'Price action — daily candles'}</h3>
        {data?.analysis && (
          <span className="muted small">
            {data.analysis.trend} · {data.analysis.structureSummary}
            {!data.analysis.lastBarComplete && ' · last bar forming'}
          </span>
        )}
      </div>
      {state === 'loading' && <p className="muted">Loading chart data…</p>}
      {state === 'error' && <p className="error">Chart data unavailable for {ticker} (bars may not be ingested yet).</p>}
      {state === 'empty' && <p className="muted">No stored candles for {ticker}.</p>}
      {summary && <p className="small muted">{summary}</p>}
      <div ref={ref} className="chart" style={{ width: '100%' }} />
      {data?.analysis && (
        <div className="section-col" style={{ marginTop: 10 }}>
          {data.analysis.breakout?.broken && (
            <p className="small">Breakout: {data.analysis.breakout.reason}</p>
          )}
          {data.analysis.pullback?.present && (
            <p className="small">Pullback: {data.analysis.pullback.reason}</p>
          )}
          <div className="pattern-list">
            {data.analysis.patterns.filter((p) => p.fresh).map((p) => (
              <button key={p.date + p.name} className="chip" onClick={() => setSelected(selected === p.date + p.name ? null : p.date + p.name)}>
                {p.date} {p.name.replace(/_/g, ' ')} · q{p.quality.toFixed(2)}
              </button>
            ))}
          </div>
          {selected && (() => {
            const p = data.analysis!.patterns.find((x) => x.date + x.name === selected);
            return p ? (
              <div className="panel inset">
                <p className="small">{p.explanation}</p>
                <p className="small muted">Invalidation: {p.invalidation}</p>
              </div>
            ) : null;
          })()}
        </div>
      )}
    </div>
  );
}
