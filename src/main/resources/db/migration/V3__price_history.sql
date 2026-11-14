-- Completed daily sessions only. One adjustment basis per symbol: rows are fully replaced when the
-- provider's adjusted history changes (split/dividend), so a stored series never mixes bases.
CREATE TABLE price_bar (
    symbol       VARCHAR(16)      NOT NULL,
    trade_date   DATE             NOT NULL,
    open_price   DOUBLE PRECISION NOT NULL,
    high_price   DOUBLE PRECISION NOT NULL,
    low_price    DOUBLE PRECISION NOT NULL,
    close_price  DOUBLE PRECISION NOT NULL,
    volume       BIGINT           NOT NULL,
    adjustment   VARCHAR(8)       NOT NULL,
    provider     VARCHAR(64)      NOT NULL,
    feed         VARCHAR(8),
    ingested_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT pk_price_bar PRIMARY KEY (symbol, trade_date),
    CONSTRAINT ck_price_bar_values CHECK (open_price > 0 AND high_price > 0 AND low_price > 0 AND close_price > 0
        AND high_price >= low_price AND volume >= 0)
);

CREATE TABLE ingestion_checkpoint (
    symbol           VARCHAR(16) PRIMARY KEY,
    last_bar_date    DATE,
    bar_count        INTEGER     NOT NULL DEFAULT 0,
    last_outcome     VARCHAR(32),
    last_success_at  TIMESTAMP WITH TIME ZONE,
    last_attempt_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    last_error       VARCHAR(1000)
);
