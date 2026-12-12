package com.familywealth.marketdata.provider;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Plain HTTPS GET with timeouts, a response size cap and limited retries on 429/5xx. Errors never
 * echo the URL, because some providers take the API key as a query parameter.
 */
public class JdkHttpFetcher implements HttpFetcher {
    private static final int MAX_BYTES = 25 * 1024 * 1024;
    private final Duration timeout;
    private final String providerName;
    private volatile HttpClient client;

    public JdkHttpFetcher(String providerName, Duration timeout) {
        this.providerName = providerName;
        this.timeout = timeout;
    }

    /** Created on first use, so a local networking problem surfaces as a provider error instead of stopping the app. */
    private HttpClient client() {
        HttpClient c = client;
        if (c == null) {
            synchronized (this) {
                if (client == null) {
                    try {
                        client = HttpClient.newBuilder().connectTimeout(timeout).followRedirects(HttpClient.Redirect.NORMAL).build();
                    } catch (RuntimeException e) {
                        throw new ProviderException("HTTP_CLIENT_UNAVAILABLE", "The server could not open network connections ("
                                + e.getClass().getSimpleName() + "). See README: Troubleshooting.");
                    }
                }
                c = client;
            }
        }
        return c;
    }

    @Override
    public String get(String url) {
        return new String(getBytes(url), StandardCharsets.UTF_8);
    }

    @Override
    public byte[] getBytes(String url) {
        ProviderException last = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(timeout)
                        .header("User-Agent", "FamilyWealthManager/1.0").header("Accept", "*/*").GET().build();
                HttpResponse<InputStream> res = client().send(req, HttpResponse.BodyHandlers.ofInputStream());
                int status = res.statusCode();
                try (InputStream in = res.body()) {
                    byte[] body = in.readNBytes(MAX_BYTES + 1);
                    if (body.length > MAX_BYTES) throw new ProviderException("RESPONSE_TOO_LARGE", providerName + " response exceeded " + MAX_BYTES + " bytes");
                    if (status == 200) return body;
                    if (status == 401 || status == 403) {
                        throw new ProviderException("PROVIDER_AUTH", providerName + " rejected the request (HTTP " + status + "). Check the API key and that your plan includes this data.");
                    }
                    if (status == 404) throw new ProviderException("NOT_FOUND", providerName + " has no data for this request (HTTP 404)");
                    last = new ProviderException("PROVIDER_HTTP_" + status, providerName + " returned HTTP " + status);
                    if (status != 429 && status < 500) throw last;
                }
            } catch (ProviderException e) {
                if (!e.code().startsWith("PROVIDER_HTTP_")) throw e;
                last = e;
            } catch (IOException e) {
                last = new ProviderException("PROVIDER_UNREACHABLE", providerName + " could not be reached: " + e.getClass().getSimpleName());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ProviderException("INTERRUPTED", "Interrupted while calling " + providerName);
            }
            try {
                Thread.sleep(1000L * attempt * attempt);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ProviderException("INTERRUPTED", "Interrupted while calling " + providerName);
            }
        }
        throw last;
    }
}
