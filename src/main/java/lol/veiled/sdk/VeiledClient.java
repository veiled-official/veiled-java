package lol.veiled.sdk;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

public final class VeiledClient {
    public static final String DEFAULT_API_BASE = "https://api.veiled.lol/api/v10";
    public static final String DEFAULT_GATEWAY_URL = "wss://gateway.veiled.lol/?v=10&encoding=json&compress=zlib-stream";

    private final String authHeader;
    private final String apiBase;
    private final HttpClient http;

    public VeiledClient(String botToken) {
        this(botToken, DEFAULT_API_BASE);
    }

    public VeiledClient(String botToken, String apiBase) {
        if (botToken == null || botToken.isBlank()) {
            throw new IllegalArgumentException("Bot token is required.");
        }
        this.authHeader = botToken.startsWith("Bot ") ? botToken : "Bot " + botToken;
        this.apiBase = apiBase.endsWith("/") ? apiBase.substring(0, apiBase.length() - 1) : apiBase;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    public String routeUrl(String path) {
        String rel = path.startsWith("/") ? path.substring(1) : path;
        return this.apiBase + "/" + rel;
    }

    public String authorizationHeader() {
        return this.authHeader;
    }

    public HttpResponse<String> get(String path) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(routeUrl(path)))
                .header("Authorization", authHeader)
                .GET()
                .build();
        return http.send(req, HttpResponse.BodyHandlers.ofString());
    }

    public static void main(String[] args) {
        VeiledClient c = new VeiledClient("123456789.secret");
        if (!"Bot 123456789.secret".equals(c.authorizationHeader())) {
            throw new AssertionError("Unexpected auth header");
        }
        if (!"https://api.veiled.lol/api/v10/guilds/1/soundboard-sounds".equals(c.routeUrl("/guilds/1/soundboard-sounds"))) {
            throw new AssertionError("Unexpected route URL");
        }
        System.out.println("veiled-java self-test passed.");
    }
}
