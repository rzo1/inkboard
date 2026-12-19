package dev.inkboard.app;

import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonStructure;
import java.io.IOException;
import java.io.StringReader;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * HTTP client of the E2E tests, like a browser: keeps the session cookie and sends the CSRF header
 * on mutating requests (the token from the last login/session answer, or a dummy before login).
 */
final class ApiClient {

    static final String CSRF_HEADER = "X-CSRF-Token";

    private final String baseUrl;
    private final HttpClient http;
    private String csrfToken;

    ApiClient(String baseUrl) {
        this.baseUrl = baseUrl;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL))
                .build();
    }

    String baseUrl() {
        return baseUrl;
    }

    HttpResponse<String> get(String path) throws IOException, InterruptedException {
        return http.send(request(path).GET().build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    HttpResponse<byte[]> getBytes(String path) throws IOException, InterruptedException {
        return http.send(request(path).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    HttpResponse<byte[]> postBytes(String path, JsonStructure body) throws IOException, InterruptedException {
        return http.send(mutating(path, "POST", body).build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    HttpResponse<String> post(String path, JsonStructure body) throws IOException, InterruptedException {
        return send(path, "POST", body);
    }

    HttpResponse<String> put(String path, JsonStructure body) throws IOException, InterruptedException {
        return send(path, "PUT", body);
    }

    /** PUT with extra request headers (name, value, name, value, ...). */
    HttpResponse<String> put(String path, JsonStructure body, String... headers) throws IOException, InterruptedException {
        HttpRequest.Builder builder = mutating(path, "PUT", body);
        for (int i = 0; i + 1 < headers.length; i += 2) {
            builder.header(headers[i], headers[i + 1]);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    HttpResponse<String> patch(String path, JsonStructure body) throws IOException, InterruptedException {
        return send(path, "PATCH", body);
    }

    HttpResponse<String> delete(String path) throws IOException, InterruptedException {
        return send(path, "DELETE", null);
    }

    /** A mutating request (with the CSRF header) plus extra headers (name, value, ...), e.g. If-Match. */
    HttpResponse<String> send(String method, String path, JsonStructure body, String... headers)
            throws IOException, InterruptedException {
        HttpRequest.Builder builder = mutating(path, method, body);
        if (headers.length > 0) {
            builder.headers(headers);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    /** A GET with exactly this Cookie header and without this client's cookie store (an old/stolen cookie). */
    HttpResponse<String> getWithCookie(String path, String cookie) throws IOException, InterruptedException {
        HttpClient plain = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        return plain.send(request(path).header("Cookie", cookie).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    /** POST of a raw body (an upload) with the CSRF header unless {@code csrf} is false. */
    HttpResponse<String> postRaw(String path, String contentType, byte[] body, boolean csrf)
            throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(Duration.ofSeconds(120))
                .header("Content-Type", contentType).POST(HttpRequest.BodyPublishers.ofByteArray(body));
        if (csrf) {
            builder.header(CSRF_HEADER, csrfToken == null ? "e2e" : csrfToken);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    String csrfToken() {
        return csrfToken;
    }

    /** A mutating request without the CSRF header. */
    HttpResponse<String> postWithoutCsrf(String path, JsonStructure body) throws IOException, InterruptedException {
        HttpRequest.Builder builder = request(path).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    /** Logs in; remembers the CSRF token of the session. */
    HttpResponse<String> login(String password) throws IOException, InterruptedException {
        HttpResponse<String> response = post("/api/admin/login", Json.createObjectBuilder().add("password", password).build());
        rememberCsrf(response);
        return response;
    }

    /** Logs in with extra request headers (name, value, name, value, ...), e.g. those of a reverse proxy. */
    HttpResponse<String> login(String password, String... headers) throws IOException, InterruptedException {
        HttpRequest.Builder builder = mutating("/api/admin/login", "POST",
                Json.createObjectBuilder().add("password", password).build());
        if (headers.length > 0) {
            builder.headers(headers);
        }
        HttpResponse<String> response = http.send(builder.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        rememberCsrf(response);
        return response;
    }

    HttpResponse<String> changePassword(String current, String next) throws IOException, InterruptedException {
        HttpResponse<String> response = post("/api/admin/password", Json.createObjectBuilder()
                .add("currentPassword", current).add("newPassword", next).build());
        rememberCsrf(response);
        return response;
    }

    private void rememberCsrf(HttpResponse<String> response) {
        if (response.statusCode() == 200) {
            JsonObject json = json(response);
            if (json.containsKey("csrfToken")) {
                csrfToken = json.getString("csrfToken");
            }
        }
    }

    private HttpResponse<String> send(String path, String method, JsonStructure body)
            throws IOException, InterruptedException {
        return http.send(mutating(path, method, body).build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpRequest.Builder mutating(String path, String method, JsonStructure body) {
        HttpRequest.Builder builder = request(path).header(CSRF_HEADER, csrfToken == null ? "e2e" : csrfToken);
        if (body == null) {
            return builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return builder.header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(Duration.ofSeconds(30));
    }

    static JsonObject json(HttpResponse<String> response) {
        try (JsonReader reader = Json.createReader(new StringReader(response.body()))) {
            return reader.readObject();
        }
    }
}
