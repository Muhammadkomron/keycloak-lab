package uz.uzcloud.keycloak.eimzo;

import com.fasterxml.jackson.databind.JsonNode;
import org.jboss.logging.Logger;
import org.keycloak.util.JsonSerialization;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Client for the two E-IMZO-SERVER endpoints authentication needs:
 * GET /frontend/challenge issues the value to be signed, POST /backend/auth
 * verifies the PKCS#7 that comes back and reports the signer's certificate.
 *
 * The challenge lives in E-IMZO-SERVER's own memory with a 120-second TTL, so it
 * is never ours to check -- we hand the signature over and read the verdict.
 */
class EimzoClient {

    private static final Logger LOG = Logger.getLogger(EimzoClient.class);

    /** E-IMZO-SERVER's own "everything worked" code; anything else is a rejection. */
    static final int STATUS_OK = 1;

    private final String baseUrl;
    private final String siteHost;
    private final HttpClient httpClient;

    EimzoClient(String baseUrl, String siteHost) {
        this.baseUrl = baseUrl == null ? null : baseUrl.replaceAll("/+$", "");
        this.siteHost = siteHost;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    boolean configured() {
        return baseUrl != null && !baseUrl.isBlank();
    }

    /** @return the value the user's key has to sign. */
    String challenge() throws EimzoException {
        JsonNode response = send(HttpRequest.newBuilder(URI.create(baseUrl + "/frontend/challenge"))
                .timeout(Duration.ofSeconds(15))
                .GET());
        requireOk(response, "challenge");
        String challenge = text(response, "challenge");
        if (challenge == null || challenge.isBlank()) {
            throw new EimzoException("E-IMZO-SERVER returned an empty challenge");
        }
        return challenge;
    }

    /**
     * Verifies the signature, the certificate chain and the revocation status, and
     * checks the challenge against the copy it kept. A single-use call: the server
     * drops the challenge whether the answer is yes or no.
     *
     * @return subjectCertificateInfo of the signer.
     */
    JsonNode auth(String pkcs7Base64, String clientIp) throws EimzoException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl + "/backend/auth"))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "text/plain")
                .POST(HttpRequest.BodyPublishers.ofString(pkcs7Base64));

        if (clientIp != null && !clientIp.isBlank()) {
            request.header("X-Real-IP", clientIp);
        }
        // E-IMZO-SERVER matches this against the API key the page installed. The JDK
        // http client refuses to set Host unless the JVM was started with
        // -Djdk.httpclient.allowRestrictedHeaders=host, so treat it as best-effort
        // and let the server complain rather than failing the login here.
        if (siteHost != null && !siteHost.isBlank()) {
            try {
                request.header("Host", siteHost);
            } catch (IllegalArgumentException e) {
                LOG.warnf("Could not set the Host header to %s -- start Keycloak with "
                        + "-Djdk.httpclient.allowRestrictedHeaders=host if E-IMZO-SERVER rejects the domain", siteHost);
            }
        }

        JsonNode response = send(request);
        requireOk(response, "auth");
        JsonNode certificate = response.get("subjectCertificateInfo");
        if (certificate == null || certificate.isNull()) {
            throw new EimzoException("E-IMZO-SERVER accepted the signature but returned no certificate info");
        }
        return certificate;
    }

    private JsonNode send(HttpRequest.Builder request) throws EimzoException {
        try {
            HttpResponse<String> response = httpClient.send(request.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                throw new EimzoException("E-IMZO-SERVER returned HTTP " + response.statusCode() + ": " + response.body());
            }
            return JsonSerialization.readValue(response.body(), JsonNode.class);
        } catch (IOException e) {
            throw new EimzoException("Failed to reach E-IMZO-SERVER", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EimzoException("Interrupted while calling E-IMZO-SERVER", e);
        }
    }

    /**
     * The endpoints answer HTTP 200 with a negative status for ordinary rejections
     * -- a revoked certificate, an expired challenge -- so the body is the verdict,
     * not the status line.
     */
    private void requireOk(JsonNode response, String what) throws EimzoException {
        JsonNode status = response.get("status");
        if (status == null || status.asInt() != STATUS_OK) {
            throw new EimzoException("E-IMZO-SERVER refused the " + what + " (status "
                    + (status == null ? "missing" : status.asInt()) + "): " + text(response, "message"));
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }
}
