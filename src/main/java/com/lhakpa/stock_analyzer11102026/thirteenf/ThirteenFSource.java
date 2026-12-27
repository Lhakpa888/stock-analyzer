package com.lhakpa.stock_analyzer11102026.thirteenf;

/** Where 13F filings come from (SEC EDGAR in production; fakes in tests). */
public interface ThirteenFSource {

    record Documents(String primaryXml, String infoTableXml) { }

    /** The manager's name and 13F filings, newest first. */
    ThirteenFParser.Submissions submissions(String cik);

    /** Cover page and information table of one filing. */
    Documents documents(String cik, String accession);
}
