CREATE TABLE symbol_master (
    symbol           varchar(16)  PRIMARY KEY,
    name             varchar(255) NOT NULL DEFAULT '',
    asset_type       varchar(8)   NOT NULL,          -- STOCK | ETF | OTHER
    listing_exchange varchar(8)   NOT NULL DEFAULT '', -- N=Nasdaq, P=NYSE Arca, A=NYSE American, Z=Cboe BZX, V=IEX
    market_category  varchar(8)   NOT NULL DEFAULT '',
    active           boolean      NOT NULL DEFAULT true,
    source           varchar(40)  NOT NULL,
    updated_at       timestamp    NOT NULL
);
CREATE INDEX idx_symbol_master_type ON symbol_master (asset_type);
CREATE INDEX idx_symbol_master_exchange ON symbol_master (listing_exchange);

CREATE TABLE index_constituent (
    index_name    varchar(16) NOT NULL,
    symbol        varchar(16) NOT NULL,
    first_seen    date        NOT NULL,
    removed_date  date,
    source        varchar(60) NOT NULL,
    PRIMARY KEY (index_name, symbol)
);
CREATE INDEX idx_index_constituent_symbol ON index_constituent (symbol);

CREATE TABLE universe_refresh (
    id          bigserial    PRIMARY KEY,
    source      varchar(40)  NOT NULL,
    rows        int          NOT NULL,
    detail      text,
    started_at  timestamp    NOT NULL,
    finished_at timestamp    NOT NULL
);

ALTER TABLE scan_run ADD COLUMN universe varchar(32) NOT NULL DEFAULT 'ALPACA_LIQUID';
