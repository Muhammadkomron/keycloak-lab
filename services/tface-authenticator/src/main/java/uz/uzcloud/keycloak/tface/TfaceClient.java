package uz.uzcloud.keycloak.tface;

import com.fasterxml.jackson.databind.JsonNode;
import org.keycloak.util.JsonSerialization;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;

/**
 * Thin client for the TFace /verify endpoint: JSON POST carrying the frame as
 * base64, behind HTTP basic auth, JSON response back.
 *
 * The transport was established by probing the live service: multipart/form-data
 * makes it answer 500 with an empty body whatever the part is called, while a JSON
 * body gets a proper 400 "No face data detected." for an image with no face in it.
 */
class TfaceClient {

    private final String url;
    private final String username;
    private final String password;
    private final String photoField;
    private final HttpClient httpClient;

    TfaceClient(String url, String username, String password, String photoField) {
        this.url = url;
        this.username = username;
        this.password = password;
        this.photoField = photoField;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    /** The service identifies the person from the frame alone (1:N) and returns their PINFL. */
    JsonNode verify(byte[] jpeg) throws TfaceException {
        if (url == null || url.isBlank()) {
            throw new TfaceException("TFace service URL is not configured");
        }

        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body(jpeg)));

        if (username != null && !username.isBlank()) {
            String credentials = Base64.getEncoder()
                    .encodeToString((username + ":" + (password == null ? "" : password)).getBytes(StandardCharsets.UTF_8));
            request.header("Authorization", "Basic " + credentials);
        }

        try {
            HttpResponse<String> response = httpClient.send(request.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                throw new TfaceException("TFace returned HTTP " + response.statusCode() + ": " + response.body());
            }
            return JsonSerialization.readValue(response.body(), JsonNode.class);
        } catch (IOException e) {
            throw new TfaceException("Failed to reach the TFace service", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TfaceException("Interrupted while calling the TFace service", e);
        }
    }

    private byte[] body(byte[] jpeg) throws TfaceException {
        String base64 = Base64.getEncoder().encodeToString(jpeg);
        try {
            return JsonSerialization.writeValueAsBytes(Map.of(photoField, base64));
        } catch (IOException e) {
            throw new TfaceException("Failed to build the TFace request body", e);
        }
    }
}
