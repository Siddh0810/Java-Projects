package com.familywealth.marketdata.provider;

/** Fetches a URL as text. Abstracted so providers can be unit-tested with recorded responses. */
@FunctionalInterface
public interface HttpFetcher {
    String get(String url);

    /** Raw bytes (e.g. a zip file). */
    default byte[] getBytes(String url) {
        return get(url).getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }
}
