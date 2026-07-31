package uz.uzcloud.keycloak.smsauth;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Thin client for the sendsms cgi-bin gateway (GET request, query-string params).
 */
public class SmsGatewayClient {

    private final String baseUrl;
    private final String username;
    private final String password;
    private final String smsc;
    private final String from;
    private final HttpClient httpClient;

    public SmsGatewayClient(String baseUrl, String username, String password, String smsc, String from) {
        this.baseUrl = baseUrl;
        this.username = username;
        this.password = password;
        this.smsc = smsc;
        this.from = from;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    public void send(String toMsisdn, String text) throws SmsGatewayException {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new SmsGatewayException("SMS gateway URL is not configured");
        }

        String query = "username=" + encode(username)
                + "&password=" + encode(password)
                + "&smsc=" + encode(smsc)
                + "&to=" + encode(toMsisdn)
                + "&text=" + encode(text)
                + "&from=" + encode(from)
                + "&charset=utf8";

        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "?" + query))
                .timeout(Duration.ofSeconds(10))
                .GET()
                .build();

        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                throw new SmsGatewayException("SMS gateway returned HTTP " + response.statusCode() + ": " + response.body());
            }
        } catch (IOException e) {
            throw new SmsGatewayException("Failed to reach SMS gateway", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SmsGatewayException("Interrupted while calling SMS gateway", e);
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }
}
