package com.prism.provider;

/**
 * A classified upstream failure. The kind decides what the failover executor does next.
 * Messages are written by the gateway (never copied from the provider) so no upstream
 * detail or credential can leak to clients.
 */
public final class ProviderException extends Exception {

    public enum Kind {
        /** Transient (500/502/504, connection reset): retry the same model with backoff. */
        RETRYABLE,
        /** Provider down, rate limited, timed out or misconfigured: go to the next model now. */
        FAILOVER,
        /** The request itself is invalid (other 4xx): no other provider will accept it either. */
        CLIENT
    }

    private final Kind kind;
    private final int upstreamStatus;

    public ProviderException(Kind kind, int upstreamStatus, String message) {
        super(message);
        this.kind = kind;
        this.upstreamStatus = upstreamStatus;
    }

    public Kind kind() {
        return kind;
    }

    public int upstreamStatus() {
        return upstreamStatus;
    }

    public static ProviderException fromStatus(int status) {
        return switch (status) {
            case 429 -> new ProviderException(Kind.FAILOVER, status, "rate limited (429)");
            case 503 -> new ProviderException(Kind.FAILOVER, status, "unavailable (503)");
            case 401, 403 -> new ProviderException(Kind.FAILOVER, status, "provider rejected gateway credentials");
            case 404 -> new ProviderException(Kind.FAILOVER, status, "model not found at provider");
            case 408, 500, 502, 504 -> new ProviderException(Kind.RETRYABLE, status, "server error (" + status + ")");
            default -> status >= 500
                    ? new ProviderException(Kind.RETRYABLE, status, "server error (" + status + ")")
                    : new ProviderException(Kind.CLIENT, status, "provider rejected the request (" + status + ")");
        };
    }
}
