package lol.veiled.sdk;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import lol.veiled.sdk.compat.VeiledJdaCompat;

public final class VeiledConformanceTest {

    private static final String TEST_TOKEN = "100001.test-secret";
    private static final String DEFAULT_SERVER_PATH =
            "F:\\Projects\\veiled-sdks\\veiled-sdk-conformance\\server\\conformance-server.mjs";

    private static int passed = 0;

    private VeiledConformanceTest() {
    }

    public static void main(String[] args) throws Exception {
        boolean unitOnly = args.length > 0 && "--unit-only".equals(args[0]);

        System.out.println("=== Veiled Java 21 SDK Test Suite ===");
        testJsonRoundTrip();
        testEd25519SignAndVerify();
        testJdaCompatUrlRewriting();
        testRestErrorNormalizationRateLimitAndAuditLogHeader();

        if (!unitOnly) {
            Path serverScript = resolveConformanceServerPath();
            if (serverScript != null) {
                runLiveLoopbackConformance(serverScript);
            } else {
                throw new AssertionError("Conformance server script not found at " + DEFAULT_SERVER_PATH);
            }
        }

        System.out.println("ALL TESTS PASSED (" + passed + " checks).");
    }

    private static void testJsonRoundTrip() {
        Map<String, Object> input = VeiledJson.obj(
                "str", "hello \"veiled\"\nline2",
                "int", 42L,
                "float", 0.75,
                "bool", true,
                "nil", null,
                "arr", List.of(1L, "two", false));
        String serialized = VeiledJson.stringify(input);
        Map<String, Object> parsed = VeiledJson.parseObject(serialized);
        assertEquals("hello \"veiled\"\nline2", parsed.get("str"), "JSON string escape round-trip");
        assertEquals(42L, parsed.get("int"), "JSON int round-trip");
        assertEquals(0.75, parsed.get("float"), "JSON float round-trip");
        assertEquals(Boolean.TRUE, parsed.get("bool"), "JSON boolean round-trip");
        assertTrue(parsed.containsKey("nil") && parsed.get("nil") == null, "JSON null round-trip");
        assertTrue(parsed.get("arr") instanceof List<?> list && list.size() == 3, "JSON array round-trip");
        pass("VeiledJson round-trip");
    }

    private static void testEd25519SignAndVerify() {
        KeyPair kp = VeiledInteractionVerifier.generateKeyPair();
        String pubHex = VeiledInteractionVerifier.toRawPublicKeyHex(kp.getPublic());
        assertEquals(64, pubHex.length(), "Raw Ed25519 public key hex length");

        String timestamp = "1735689600";
        String body = "{\"type\":1,\"id\":\"100001\"}";
        String sigHex = VeiledInteractionVerifier.sign(kp.getPrivate(), timestamp, body);
        assertEquals(128, sigHex.length(), "Ed25519 signature hex length");

        VeiledInteractionVerifier verifier = new VeiledInteractionVerifier(pubHex);
        assertTrue(verifier.verify(sigHex, timestamp, body), "Valid Ed25519 signature verifies");
        assertTrue(VeiledInteractionVerifier.verify(pubHex, sigHex, timestamp, body), "Static verify succeeds");
        assertTrue(!verifier.verify(sigHex, timestamp, "{\"type\":2}"), "Tampered body rejected");
        assertTrue(!verifier.verify(sigHex, "1735689601", body), "Tampered timestamp rejected");
        assertTrue(!verifier.verify("not-hex", timestamp, body), "Malformed hex signature rejected");
        assertTrue(!verifier.verify("00".repeat(32), timestamp, body), "Wrong-length signature rejected");
        pass("VeiledInteractionVerifier Ed25519 sign/verify");
    }

    private static void testJdaCompatUrlRewriting() {
        assertEquals(
                "https://api.veiled.lol/api/v10/users/@me",
                VeiledJdaCompat.rewriteUrl("https://discord.com/api/v10/users/@me"),
                "Rewrite discord.com/api/v10");
        assertEquals(
                "https://api.veiled.lol/api/v10/channels/400001/messages",
                VeiledJdaCompat.rewriteUrl("https://discordapp.com/api/v10/channels/400001/messages"),
                "Rewrite discordapp.com/api/v10");
        assertEquals(
                "https://api.veiled.lol/api/v10/guilds/200001",
                VeiledJdaCompat.rewriteUrl("https://canary.discord.com/api/v10/guilds/200001"),
                "Rewrite canary.discord.com/api/v10");
        assertEquals(
                "https://api.veiled.lol/api/v10/guilds/200001",
                VeiledJdaCompat.rewriteUrl("https://ptb.discord.com/api/v10/guilds/200001"),
                "Rewrite ptb.discord.com/api/v10");
        assertEquals(
                "wss://gateway.veiled.lol/?v=10&encoding=json&compress=zlib-stream",
                VeiledJdaCompat.rewriteUrl("wss://gateway.discord.gg/?v=10&encoding=json&compress=zlib-stream"),
                "Rewrite Gateway WebSocket URL");
        assertEquals(
                "https://cdn.veiled.lol/avatars/100001/abc.png",
                VeiledJdaCompat.rewriteUrl("https://cdn.discordapp.com/avatars/100001/abc.png"),
                "Rewrite CDN URL");
        assertEquals(
                "https://example.com/api/v10/users/@me",
                VeiledJdaCompat.rewriteUrl("https://example.com/api/v10/users/@me"),
                "Preserve non-Discord URL unchanged");
        assertEquals(
                URI.create("https://api.veiled.lol/api/v10/users/@me"),
                VeiledJdaCompat.rewriteUri(URI.create("https://discord.com/api/v10/users/@me")),
                "Rewrite URI helper");
        pass("VeiledJdaCompat URL rewriting");
    }

    private static void testRestErrorNormalizationRateLimitAndAuditLogHeader() throws Exception {
        AtomicInteger retrySuccessCalls = new AtomicInteger(0);
        AtomicInteger retryExhaustCalls = new AtomicInteger(0);
        AtomicReference<String> capturedAuditReason = new AtomicReference<>();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v10/err/400", ex -> sendJson(ex, 400, "{\"code\":50035,\"message\":\"Invalid Form Body\"}"));
        server.createContext("/api/v10/err/401", ex -> sendJson(ex, 401, "{\"code\":0,\"message\":\"401: Unauthorized\"}"));
        server.createContext("/api/v10/err/403", ex -> sendJson(ex, 403, "{\"code\":50013,\"message\":\"Missing Permissions\"}"));
        server.createContext("/api/v10/err/404", ex -> sendJson(ex, 404, "{\"code\":10003,\"message\":\"Unknown Channel\"}"));
        server.createContext("/api/v10/err/500", ex -> sendJson(ex, 500, "{\"code\":0,\"message\":\"Internal Server Error\"}"));
        server.createContext("/api/v10/err/501", ex -> sendJson(ex, 501, "{\"code\":0,\"message\":\"Not Implemented\"}"));
        server.createContext("/api/v10/err/plain500", ex -> {
            byte[] bytes = "upstream error".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "text/plain");
            ex.sendResponseHeaders(500, bytes.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.createContext("/api/v10/rl/recover", ex -> {
            int attempt = retrySuccessCalls.incrementAndGet();
            if (attempt < 3) {
                ex.getResponseHeaders().set("Retry-After", "0.01");
                sendJson(ex, 429, "{\"message\":\"You are being rate limited.\",\"retry_after\":0.01}");
            } else {
                sendJson(ex, 200, "{\"ok\":true,\"attempt\":" + attempt + "}");
            }
        });
        server.createContext("/api/v10/rl/exhaust", ex -> {
            retryExhaustCalls.incrementAndGet();
            ex.getResponseHeaders().set("Retry-After", "0.01");
            sendJson(ex, 429, "{\"message\":\"You are being rate limited.\",\"retry_after\":0.01}");
        });
        server.createContext("/api/v10/audit", ex -> {
            capturedAuditReason.set(ex.getRequestHeaders().getFirst("X-Audit-Log-Reason"));
            ex.sendResponseHeaders(204, -1);
            ex.close();
        });
        server.start();

        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/v10";

            try (VeiledRestClient rest = new VeiledRestClient(TEST_TOKEN, baseUrl, 0)) {
                int[][] expectedErrors = new int[][] {
                        {400, 50035},
                        {401, 0},
                        {403, 50013},
                        {404, 10003},
                        {500, 0},
                        {501, 0}
                };
                String[] expectedMessages = new String[] {
                        "Invalid Form Body",
                        "401: Unauthorized",
                        "Missing Permissions",
                        "Unknown Channel",
                        "Internal Server Error",
                        "Not Implemented"
                };

                for (int i = 0; i < expectedErrors.length; i++) {
                    int status = expectedErrors[i][0];
                    int code = expectedErrors[i][1];
                    String msg = expectedMessages[i];
                    boolean threw = false;
                    try {
                        rest.requestObject("GET", "/err/" + status, null, null);
                    } catch (VeiledApiException apiEx) {
                        threw = true;
                        assertEquals(status, apiEx.getStatusCode(), "HTTP " + status + " statusCode");
                        assertEquals(code, apiEx.getErrorCode(), "HTTP " + status + " errorCode");
                        assertTrue(apiEx.getMessage().contains(msg), "HTTP " + status + " message contains " + msg);
                        assertTrue(apiEx.getResponseBody().contains(msg), "HTTP " + status + " responseBody");
                    }
                    assertTrue(threw, "Expected VeiledApiException for HTTP " + status);
                }

                boolean plainThrew = false;
                try {
                    rest.requestObject("GET", "/err/plain500", null, null);
                } catch (VeiledApiException apiEx) {
                    plainThrew = true;
                    assertEquals(500, apiEx.getStatusCode(), "Plain 500 statusCode");
                    assertEquals(0, apiEx.getErrorCode(), "Plain 500 errorCode");
                    assertEquals("upstream error", apiEx.getResponseBody(), "Plain 500 responseBody");
                }
                assertTrue(plainThrew, "Expected VeiledApiException for plain-text 500");
                pass("REST HTTP 400/401/403/404/500/501 VeiledApiException normalization");
            }

            try (VeiledRestClient retryClient = new VeiledRestClient(TEST_TOKEN, baseUrl, 3)) {
                Map<String, Object> recovered = retryClient.requestObject("GET", "/rl/recover", null, null);
                assertEquals(Boolean.TRUE, recovered.get("ok"), "429 retry recovery ok");
                assertEquals(3, retrySuccessCalls.get(), "429 retry recovery attempt count");
            }

            try (VeiledRestClient exhaustClient = new VeiledRestClient(TEST_TOKEN, baseUrl, 2)) {
                boolean exhausted = false;
                try {
                    exhaustClient.requestObject("GET", "/rl/exhaust", null, null);
                } catch (VeiledApiException apiEx) {
                    exhausted = true;
                    assertEquals(429, apiEx.getStatusCode(), "429 exhaustion statusCode");
                    assertTrue(apiEx.getMessage().contains("rate limited"), "429 exhaustion message");
                }
                assertTrue(exhausted, "Expected VeiledApiException when 429 retries exhaust");
                assertEquals(3, retryExhaustCalls.get(), "429 exhaustion attempt count (maxRetries + 1)");
                pass("REST 429 retry recovery & exhaustion");
            }

            try (VeiledRestClient auditClient = new VeiledRestClient(TEST_TOKEN, baseUrl, 0)) {
                auditClient.request("DELETE", "/audit", null, "Spam wave: caf\u00e9 & cleanup/test");
                assertEquals(
                        "Spam%20wave%3A%20caf%C3%A9%20%26%20cleanup%2Ftest",
                        capturedAuditReason.get(),
                        "X-Audit-Log-Reason percent-encoding with %20 spaces");
                pass("REST X-Audit-Log-Reason percent-encoding");
            }
        } finally {
            server.stop(0);
        }
    }

    private static void sendJson(com.sun.net.httpserver.HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static void runLiveLoopbackConformance(Path serverScript) throws Exception {
        int port = findFreePort();
        String serverFileUri = serverScript.toAbsolutePath().toUri().toString();
        String bootstrap = "import { createConformanceServer } from '" + serverFileUri + "';"
                + "const srv = createConformanceServer({ port: Number(process.env.PORT) });"
                + "await srv.start();";
        ProcessBuilder pb = new ProcessBuilder("node", "--input-type=module", "-e", bootstrap);
        pb.environment().put("PORT", String.valueOf(port));
        pb.inheritIO();
        Process serverProc = pb.start();

        try {
            waitForHealth(port);
            String baseUrl = "http://127.0.0.1:" + port + "/api/v10";
            String gatewayUrl = "ws://127.0.0.1:" + port + "/?v=10&encoding=json&compress=zlib-stream";

            try (VeiledRestClient rest = new VeiledRestClient(TEST_TOKEN, baseUrl)) {

                Map<String, Object> me = rest.getCurrentUser();
                assertEquals("100001", me.get("id"), "GET /users/@me id");
                Map<String, Object> patchedMe = rest.modifyCurrentUser(
                        "veiled_java_bot",
                        "data:image/png;base64,iVBORw0KGgo=");
                assertEquals("avatar_hash_1", patchedMe.get("avatar"), "PATCH /users/@me data URI avatar");
                pass("REST users/@me & data URI avatar");

                assertEquals("200001", rest.getGuild("200001").get("id"), "GET /guilds/200001");
                assertEquals("400001", rest.getChannel("400001").get("id"), "GET /channels/400001");
                pass("REST guild & channel");

                Map<String, Object> msg = rest.createMessage("400001", "hello from veiled-java");
                String msgId = String.valueOf(msg.get("id"));
                Map<String, Object> edited = rest.editMessage("400001", msgId, VeiledJson.obj("content", "edited"));
                assertEquals("edited", edited.get("content"), "PATCH message");
                rest.deleteMessage("400001", msgId, "conformance cleanup");
                Map<String, Object> uploaded = rest.createMessageWithFile(
                        "400001",
                        VeiledJson.obj("content", "with attachment"),
                        "hello.txt",
                        "text/plain",
                        "veiled-attachment".getBytes(StandardCharsets.UTF_8));
                assertTrue(uploaded.get("id") != null, "Multipart upload message id");
                pass("REST messages CRUD + multipart + audit-log reason");

                Map<String, Object> pollMsg = rest.createPoll("400001", "Best JVM?", List.of("Java 21", "Kotlin"), 24, false);
                String pollMsgId = String.valueOf(pollMsg.get("id"));
                Map<String, Object> voters = rest.getPollAnswerVoters("400001", pollMsgId, 1);
                assertTrue(voters.get("users") instanceof List<?>, "Poll voters list");
                Map<String, Object> expired = rest.expirePoll("400001", pollMsgId);
                assertEquals(pollMsgId, expired.get("id"), "Poll expire id");
                pass("REST polls create/voters/expire");

                Map<String, Object> cmd = rest.createGlobalCommand("100001", VeiledJson.obj(
                        "name", "ping",
                        "description", "Ping command"));
                String cmdId = String.valueOf(cmd.get("id"));
                Map<String, Object> perms = rest.editApplicationCommandPermissions(
                        "100001",
                        "200001",
                        cmdId,
                        List.of(VeiledJson.obj("id", "300001", "type", 2, "permission", true)));
                assertEquals("200001", perms.get("guild_id"), "Command permissions v2");
                pass("REST commands & permissions v2");

                Map<String, Object> joined = rest.addGuildMember("200001", "300002", "oauth_tok", "NewNick", List.of());
                assertEquals("NewNick", joined.get("nick"), "guilds.join");
                Map<String, Object> patchedMember = rest.modifyGuildMember(
                        "200001",
                        "300002",
                        VeiledJson.obj("nick", "Updated", "flags", 4),
                        "member update");
                assertEquals(4L, patchedMember.get("flags"), "PATCH member flags");
                Map<String, Object> bulkBan = rest.bulkGuildBan("200001", List.of("300002"), 3600, "spam");
                assertTrue(bulkBan.get("banned_users") instanceof List<?>, "bulk-ban");
                Map<String, Object> prune = rest.beginGuildPrune("200001", 7, "inactive prune");
                assertEquals(2L, prune.get("pruned"), "guild prune");
                pass("REST members (guilds.join, flags, bulk-ban, prune)");

                List<Object> defaults = rest.listDefaultSoundboardSounds();
                assertTrue(!defaults.isEmpty(), "soundboard defaults");
                Map<String, Object> createdSound = rest.createGuildSoundboardSound(
                        "200001",
                        "airhorn",
                        "data:audio/ogg;base64,T2dnUw==",
                        0.75,
                        "add airhorn");
                assertEquals(0.75, createdSound.get("volume"), "soundboard float volume");
                Map<String, Object> soundList = rest.listGuildSoundboardSounds("200001");
                assertTrue(soundList.get("items") instanceof List<?>, "soundboard list");
                rest.sendSoundboardSound("400001", "700001", "200001");
                pass("REST soundboard CRUD + float volume + send");

                Map<String, Object> rule = rest.createAutoModerationRule("200001", VeiledJson.obj(
                        "name", "Block bad words",
                        "event_type", 1,
                        "trigger_type", 1), "automod setup");
                assertEquals("800001", rule.get("id"), "automod create");
                assertTrue(!rest.listAutoModerationRules("200001").isEmpty(), "automod list");
                assertTrue(rest.getGuildAuditLog("200001").containsKey("audit_log_entries"), "audit logs");
                Map<String, Object> stage = rest.createStageInstance("400002", "Java 21 Launch", 2, "start stage");
                assertEquals("900001", stage.get("id"), "stage create");
                Map<String, Object> wh = rest.createWebhook("400001", "VeiledHook", null, "create webhook");
                Map<String, Object> whMsg = rest.executeWebhook(
                        String.valueOf(wh.get("id")),
                        String.valueOf(wh.get("token")),
                        VeiledJson.obj("content", "hook ping"));
                assertEquals("920001", whMsg.get("id"), "webhook execute");
                List<Object> meta = rest.updateApplicationRoleConnectionMetadata("100001", List.of(
                        VeiledJson.obj("type", 2, "key", "level", "name", "Level", "description", "Player level")));
                assertEquals(1, meta.size(), "role connections metadata");
                Map<String, Object> ent = rest.createTestEntitlement("100001", "990001", "300001", 2);
                assertEquals("950001", ent.get("id"), "test entitlement create");
                pass("REST AutoMod, audit logs, stage, webhooks, role-connections, entitlements");

                Map<String, Object> rateLimitRes = rest.requestObject("GET", "/test/ratelimit", null, null);
                assertEquals(Boolean.TRUE, rateLimitRes.get("ok"), "429 Retry-After automatic retry");
                pass("REST automatic 429 Retry-After retry");

                boolean got400 = false;
                try {
                    rest.getChannel("123456789012345678901");
                } catch (VeiledApiException ex) {
                    got400 = ex.getStatusCode() == 400 && ex.getErrorCode() == 50035;
                }
                assertTrue(got400, "Oversized ID returns 400 (code 50035)");
                pass("REST oversized snowflake ID 400 guard");
            }

            runGatewayConformance(gatewayUrl);

            Map<String, Object> report = fetchReport(port);
            @SuppressWarnings("unchecked")
            List<Object> recordedList = (List<Object>) report.get("scenarios");
            Set<String> recorded = new TreeSet<>();
            for (Object s : recordedList) {
                recorded.add(String.valueOf(s));
            }
            List<String> expectedScenarios = List.of(
                    "audit_log_reason", "audit_logs", "auth", "automod_create", "automod_list",
                    "bulk_ban", "command_permissions_v2", "create_message", "create_poll",
                    "data_uri_avatar", "delete_message", "edit_message", "entitlement_create",
                    "gateway_heartbeat", "gateway_identify", "gateway_request_members",
                    "gateway_resume", "gateway_voice_state", "gateway_zlib_stream",
                    "get_channel", "get_guild", "get_me", "guild_prune", "guilds_join",
                    "multipart_upload", "oversized_id_400", "patch_member", "poll_expire",
                    "poll_voters", "rate_limit_retry", "register_commands", "role_connections_meta",
                    "soundboard_create", "soundboard_defaults", "soundboard_list", "soundboard_send",
                    "stage_create", "webhook_create", "webhook_execute");
            for (String scenario : expectedScenarios) {
                assertTrue(recorded.contains(scenario), "Conformance server recorded scenario: " + scenario);
            }
            pass("Conformance report verified (" + recorded.size() + " scenarios recorded)");
        } finally {
            serverProc.destroyForcibly();
            serverProc.waitFor(3, TimeUnit.SECONDS);
        }
    }

    private static void runGatewayConformance(String gatewayUrl) throws Exception {
        CountDownLatch readyLatch = new CountDownLatch(1);
        CountDownLatch ackLatch = new CountDownLatch(1);
        CountDownLatch membersLatch = new CountDownLatch(1);
        CountDownLatch resumedLatch = new CountDownLatch(1);
        AtomicReference<String> sessionRef = new AtomicReference<>();

        try (VeiledGatewayClient gw = new VeiledGatewayClient(TEST_TOKEN, gatewayUrl, 513)) {
            gw.onDispatch((event, data) -> {
                switch (event) {
                    case "READY" -> {
                        sessionRef.set(String.valueOf(data.get("session_id")));
                        readyLatch.countDown();
                    }
                    case "GUILD_MEMBERS_CHUNK" -> membersLatch.countDown();
                    case "RESUMED" -> resumedLatch.countDown();
                    default -> {

                    }
                }
            });
            gw.onHeartbeatAck(ackLatch::countDown);

            gw.connect().get(5, TimeUnit.SECONDS);
            assertTrue(readyLatch.await(5, TimeUnit.SECONDS), "Gateway READY received over zlib-stream");
            assertEquals("conformance-session-1", sessionRef.get(), "Gateway session_id");

            gw.sendHeartbeat().get(5, TimeUnit.SECONDS);
            assertTrue(ackLatch.await(5, TimeUnit.SECONDS), "Gateway HEARTBEAT_ACK received");

            gw.requestGuildMembers("200001", "", 10).get(5, TimeUnit.SECONDS);
            assertTrue(membersLatch.await(5, TimeUnit.SECONDS), "Gateway GUILD_MEMBERS_CHUNK received");

            gw.updateVoiceState("200001", "400002", false, false).get(5, TimeUnit.SECONDS);

            gw.sendResume(sessionRef.get(), gw.getSequence()).get(5, TimeUnit.SECONDS);
            assertTrue(resumedLatch.await(5, TimeUnit.SECONDS), "Gateway RESUMED received");
            pass("Gateway v10 zlib-stream (HELLO, IDENTIFY, READY, HEARTBEAT/ACK, MEMBERS, VOICE, RESUME)");
        }
    }

    private static Path resolveConformanceServerPath() {
        String envPath = System.getenv("CONFORMANCE_SERVER_PATH");
        if (envPath != null && !envPath.isBlank()) {
            Path p = Path.of(envPath);
            if (Files.isRegularFile(p)) {
                return p;
            }
        }
        Path absolute = Path.of(DEFAULT_SERVER_PATH);
        if (Files.isRegularFile(absolute)) {
            return absolute;
        }
        Path relative = Path.of("..", "veiled-sdk-conformance", "server", "conformance-server.mjs");
        if (Files.isRegularFile(relative)) {
            return relative;
        }
        return null;
    }

    private static int findFreePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static void waitForHealth(int port) throws Exception {
        try (HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(2))
                .build()) {
            URI healthUri = URI.create("http://127.0.0.1:" + port + "/health");
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (System.nanoTime() < deadline) {
                try {
                    HttpResponse<String> resp = client.send(
                            HttpRequest.newBuilder(healthUri).GET().build(),
                            HttpResponse.BodyHandlers.ofString());
                    if (resp.statusCode() == 200) {
                        return;
                    }
                } catch (IOException ignored) {

                }
                Thread.sleep(50);
            }
            throw new IllegalStateException("Conformance server did not become healthy on port " + port);
        }
    }

    private static Map<String, Object> fetchReport(int port) throws Exception {
        try (HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            HttpResponse<String> resp = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/__conformance/report")).GET().build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            assertEquals(200, resp.statusCode(), "GET /__conformance/report status");
            return VeiledJson.parseObject(resp.body());
        }
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("Assertion failed: " + message);
        }
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(message + " — expected <" + expected + "> but got <" + actual + ">");
        }
    }

    private static void pass(String label) {
        passed++;
        System.out.println("  [PASS] " + label);
    }
}
