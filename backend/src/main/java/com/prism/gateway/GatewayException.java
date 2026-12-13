package com.prism.gateway;

import java.util.Map;

/**
 * A rejection or failure with a distinct OpenAI-style error {@code type}, an HTTP status and
 * the status string written to the request log.
 */
public final class GatewayException extends Exception {

    private final int httpStatus;
    private final String type;
    private final String logStatus;
    private final Map<String, String> headers;
    private final int retries;

    public GatewayException(int httpStatus, String type, String logStatus, String message) {
        this(httpStatus, type, logStatus, message, Map.of(), 0);
    }

    public GatewayException(int httpStatus, String type, String logStatus, String message,
                            Map<String, String> headers, int retries) {
        super(message);
        this.httpStatus = httpStatus;
        this.type = type;
        this.logStatus = logStatus;
        this.headers = Map.copyOf(headers);
        this.retries = retries;
    }

    public int httpStatus() { return httpStatus; }
    public String type() { return type; }
    public String logStatus() { return logStatus; }
    public Map<String, String> headers() { return headers; }
    public int retries() { return retries; }
}
