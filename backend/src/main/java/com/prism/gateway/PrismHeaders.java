package com.prism.gateway;

/** The x-prism-* response header contract. */
public final class PrismHeaders {

    public static final String PROVIDER = "x-prism-provider";
    public static final String CACHE = "x-prism-cache";
    public static final String FALLBACK = "x-prism-fallback";
    public static final String COST = "x-prism-cost-usd";
    public static final String REQUEST_ID = "x-prism-request-id";
    public static final String ROUTE = "x-prism-route";
    public static final String RETRIES = "x-prism-retries";
    public static final String CACHE_SIMILARITY = "x-prism-cache-similarity";

    public static final String[] ALL = {PROVIDER, CACHE, FALLBACK, COST, REQUEST_ID, ROUTE, RETRIES, CACHE_SIMILARITY};

    private PrismHeaders() {
    }
}
