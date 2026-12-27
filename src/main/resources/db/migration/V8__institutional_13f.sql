-- SEC Form 13F holdings of a user-editable list of tracked managers.
-- Point-in-time: a holding is known to analysis only on/after its filing's filed_at date.

CREATE TABLE institutional_manager (
    cik            VARCHAR(10)  PRIMARY KEY,           -- zero-padded 10-digit SEC CIK
    name           VARCHAR(200) NOT NULL,
    active         BOOLEAN      NOT NULL DEFAULT TRUE,
    added_at       TIMESTAMP    NOT NULL,
    last_loaded_at TIMESTAMP,
    last_error     VARCHAR(500)
);

-- One row per 13F-HR / 13F-HR/A. Written after its holdings, so a row here means "fully loaded".
CREATE TABLE filing_13f (
    accession        VARCHAR(25)  PRIMARY KEY,
    cik              VARCHAR(10)  NOT NULL,
    form_type        VARCHAR(10)  NOT NULL,
    period_of_report DATE         NOT NULL,
    filed_at         DATE         NOT NULL,
    amendment_type   VARCHAR(16),                       -- NULL (original) | RESTATEMENT | NEW HOLDINGS
    total_value_usd  BIGINT       NOT NULL,
    holdings_count   INTEGER      NOT NULL,
    loaded_at        TIMESTAMP    NOT NULL
);
CREATE INDEX idx_filing_13f_cik ON filing_13f (cik, period_of_report);

-- Information-table rows summed per CUSIP (long shares only; options and debt excluded). Value in dollars.
CREATE TABLE holding_13f (
    accession      VARCHAR(25)  NOT NULL,
    cusip          VARCHAR(9)   NOT NULL,
    issuer         VARCHAR(200),
    title_of_class VARCHAR(100),
    shares         BIGINT       NOT NULL,
    value_usd      BIGINT       NOT NULL,
    PRIMARY KEY (accession, cusip)
);
CREATE INDEX idx_holding_13f_cusip ON holding_13f (cusip);

-- OpenFIGI CUSIP -> US ticker cache. ticker NULL = no US listing found (retried after 30 days).
CREATE TABLE cusip_map (
    cusip         VARCHAR(9)   PRIMARY KEY,
    ticker        VARCHAR(16),
    name          VARCHAR(200),
    exch_code     VARCHAR(8),
    security_type VARCHAR(40),
    looked_up_at  TIMESTAMP    NOT NULL
);
CREATE INDEX idx_cusip_map_ticker ON cusip_map (ticker);

-- Seed list (editable in the Managers tab). CIKs verified against EDGAR submissions on 2026-11-29;
-- each had a 13F-HR filed in 2026.
INSERT INTO institutional_manager (cik, name, added_at) VALUES
    ('0001067983', 'Berkshire Hathaway Inc', CURRENT_TIMESTAMP),
    ('0001336528', 'Pershing Square Capital Management, L.P.', CURRENT_TIMESTAMP),
    ('0001061768', 'Baupost Group LLC', CURRENT_TIMESTAMP),
    ('0001656456', 'Appaloosa LP', CURRENT_TIMESTAMP),
    ('0001112520', 'Akre Capital Management LLC', CURRENT_TIMESTAMP),
    ('0001096343', 'Markel Group Inc.', CURRENT_TIMESTAMP),
    ('0001709323', 'Himalaya Capital Management LLC', CURRENT_TIMESTAMP),
    ('0001536411', 'Duquesne Family Office LLC', CURRENT_TIMESTAMP),
    ('0001040273', 'Third Point LLC', CURRENT_TIMESTAMP),
    ('0001061165', 'Lone Pine Capital LLC', CURRENT_TIMESTAMP),
    ('0001167483', 'Tiger Global Management LLC', CURRENT_TIMESTAMP),
    ('0000200217', 'Dodge & Cox', CURRENT_TIMESTAMP),
    ('0001569205', 'Fundsmith LLP', CURRENT_TIMESTAMP),
    ('0001034524', 'Polen Capital Management LLC', CURRENT_TIMESTAMP);
