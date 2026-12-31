package lol.veiled.sdk;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public final class VeiledRestClient implements AutoCloseable {

    public static final String DEFAULT_BASE_URL = "https://api.veiled.lol/api/v10";

    private static final String USER_AGENT = "VeiledJava/1.0.0 (+https://veiled.lol)";
    private static final int DEFAULT_MAX_RETRIES = 5;

    private final String token;
    private final String baseUrl;
    private final HttpClient httpClient;
    private final int maxRetries;

    public VeiledRestClient(String token) {
        this(token, DEFAULT_BASE_URL, DEFAULT_MAX_RETRIES);
    }

    public VeiledRestClient(String token, String baseUrl) {
        this(token, baseUrl, DEFAULT_MAX_RETRIES);
    }

    public VeiledRestClient(String token, String baseUrl, int maxRetries) {
        this.token = Objects.requireNonNull(token, "token must not be null");
        String trimmed = Objects.requireNonNull(baseUrl, "baseUrl must not be null");
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        this.baseUrl = trimmed;
        this.maxRetries = Math.max(0, maxRetries);
        HttpClient.Builder clientBuilder = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(30));
        if (this.baseUrl.startsWith("http://")) {
            clientBuilder.version(HttpClient.Version.HTTP_1_1);
        }
        this.httpClient = clientBuilder.build();
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public Map<String, Object> getCurrentUser() {
        return requestObject("GET", "/users/@me", null, null);
    }

    public Map<String, Object> modifyCurrentUser(String username, String avatarDataUri) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (username != null) {
            body.put("username", username);
        }
        if (avatarDataUri != null) {
            body.put("avatar", avatarDataUri);
        }
        return requestObject("PATCH", "/users/@me", body, null);
    }

    public Map<String, Object> getGuild(String guildId) {
        return requestObject("GET", "/guilds/" + guildId, null, null);
    }

    public Map<String, Object> getChannel(String channelId) {
        return requestObject("GET", "/channels/" + channelId, null, null);
    }

    public Map<String, Object> createMessage(String channelId, String content) {
        return createMessage(channelId, VeiledJson.obj("content", content));
    }

    public Map<String, Object> createMessage(String channelId, Map<String, Object> body) {
        return requestObject("POST", "/channels/" + channelId + "/messages", body, null);
    }

    public Map<String, Object> createMessageWithFile(
            String channelId,
            Map<String, Object> payload,
            String fileName,
            String contentType,
            byte[] fileBytes) {
        String boundary = "VeiledBoundary" + UUID.randomUUID().toString().replace("-", "");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            String payloadJson = VeiledJson.stringify(payload == null ? Map.of() : payload);
            out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
            out.write("Content-Disposition: form-data; name=\"payload_json\"\r\n".getBytes(StandardCharsets.UTF_8));
            out.write("Content-Type: application/json\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            out.write(payloadJson.getBytes(StandardCharsets.UTF_8));
            out.write("\r\n".getBytes(StandardCharsets.UTF_8));

            out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(("Content-Disposition: form-data; name=\"files[0]\"; filename=\"" + fileName + "\"\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            out.write(("Content-Type: " + (contentType != null ? contentType : "application/octet-stream") + "\r\n\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            out.write(fileBytes);
            out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException("Failed to build multipart body", e);
        }
        Object res = sendRaw(
                "POST",
                "/channels/" + channelId + "/messages",
                out.toByteArray(),
                "multipart/form-data; boundary=" + boundary,
                null);
        return asObject(res);
    }

    public Map<String, Object> editMessage(String channelId, String messageId, Map<String, Object> body) {
        return requestObject("PATCH", "/channels/" + channelId + "/messages/" + messageId, body, null);
    }

    public void deleteMessage(String channelId, String messageId) {
        deleteMessage(channelId, messageId, null);
    }

    public void deleteMessage(String channelId, String messageId, String reason) {
        request("DELETE", "/channels/" + channelId + "/messages/" + messageId, null, reason);
    }

    public Map<String, Object> createPoll(
            String channelId,
            String question,
            List<String> answers,
            int durationHours,
            boolean allowMultiselect) {
        List<Map<String, Object>> answerObjects = new ArrayList<>();
        for (int i = 0; i < answers.size(); i++) {
            answerObjects.add(VeiledJson.obj(
                    "answer_id", i + 1,
                    "poll_media", VeiledJson.obj("text", answers.get(i))));
        }
        Map<String, Object> poll = VeiledJson.obj(
                "question", VeiledJson.obj("text", question),
                "answers", answerObjects,
                "duration", durationHours,
                "allow_multiselect", allowMultiselect);
        return createMessage(channelId, VeiledJson.obj("poll", poll));
    }

    public Map<String, Object> getPollAnswerVoters(String channelId, String messageId, int answerId) {
        return requestObject(
                "GET",
                "/channels/" + channelId + "/polls/" + messageId + "/answers/" + answerId,
                null,
                null);
    }

    public Map<String, Object> expirePoll(String channelId, String messageId) {
        return requestObject(
                "POST",
                "/channels/" + channelId + "/polls/" + messageId + "/expire",
                Map.of(),
                null);
    }

    public Map<String, Object> createGlobalCommand(String applicationId, Map<String, Object> command) {
        return requestObject("POST", "/applications/" + applicationId + "/commands", command, null);
    }

    public List<Object> bulkOverwriteGlobalCommands(String applicationId, List<Map<String, Object>> commands) {
        return requestArray("PUT", "/applications/" + applicationId + "/commands", commands, null);
    }

    public Map<String, Object> editApplicationCommandPermissions(
            String applicationId,
            String guildId,
            String commandId,
            List<Map<String, Object>> permissions) {
        return requestObject(
                "PUT",
                "/applications/" + applicationId + "/guilds/" + guildId + "/commands/" + commandId + "/permissions",
                VeiledJson.obj("permissions", permissions),
                null);
    }

    public Map<String, Object> addGuildMember(
            String guildId,
            String userId,
            String accessToken,
            String nick,
            List<String> roles) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("access_token", accessToken);
        if (nick != null) {
            body.put("nick", nick);
        }
        if (roles != null) {
            body.put("roles", roles);
        }
        return requestObject("PUT", "/guilds/" + guildId + "/members/" + userId, body, null);
    }

    public Map<String, Object> modifyGuildMember(
            String guildId,
            String userId,
            Map<String, Object> body,
            String reason) {
        return requestObject("PATCH", "/guilds/" + guildId + "/members/" + userId, body, reason);
    }

    public Map<String, Object> bulkGuildBan(
            String guildId,
            List<String> userIds,
            int deleteMessageSeconds,
            String reason) {
        Map<String, Object> body = VeiledJson.obj(
                "user_ids", userIds,
                "delete_message_seconds", deleteMessageSeconds);
        return requestObject("POST", "/guilds/" + guildId + "/bulk-ban", body, reason);
    }

    public Map<String, Object> getGuildPruneCount(String guildId, int days) {
        return requestObject("GET", "/guilds/" + guildId + "/prune?days=" + days, null, null);
    }

    public Map<String, Object> beginGuildPrune(String guildId, int days, String reason) {
        return requestObject("POST", "/guilds/" + guildId + "/prune", VeiledJson.obj("days", days), reason);
    }

    public List<Object> listDefaultSoundboardSounds() {
        return requestArray("GET", "/soundboard-default-sounds", null, null);
    }

    public Map<String, Object> listGuildSoundboardSounds(String guildId) {
        return requestObject("GET", "/guilds/" + guildId + "/soundboard-sounds", null, null);
    }

    public Map<String, Object> createGuildSoundboardSound(
            String guildId,
            String name,
            String soundDataUri,
            double volume,
            String reason) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("sound", soundDataUri);
        body.put("volume", volume);
        return requestObject("POST", "/guilds/" + guildId + "/soundboard-sounds", body, reason);
    }

    public Map<String, Object> modifyGuildSoundboardSound(
            String guildId,
            String soundId,
            Map<String, Object> body,
            String reason) {
        return requestObject("PATCH", "/guilds/" + guildId + "/soundboard-sounds/" + soundId, body, reason);
    }

    public void deleteGuildSoundboardSound(String guildId, String soundId, String reason) {
        request("DELETE", "/guilds/" + guildId + "/soundboard-sounds/" + soundId, null, reason);
    }

    public void sendSoundboardSound(String channelId, String soundId, String sourceGuildId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("sound_id", soundId);
        if (sourceGuildId != null) {
            body.put("source_guild_id", sourceGuildId);
        }
        request("POST", "/channels/" + channelId + "/send-soundboard-sound", body, null);
    }

    public List<Object> listAutoModerationRules(String guildId) {
        return requestArray("GET", "/guilds/" + guildId + "/auto-moderation/rules", null, null);
    }

    public Map<String, Object> createAutoModerationRule(
            String guildId,
            Map<String, Object> body,
            String reason) {
        return requestObject("POST", "/guilds/" + guildId + "/auto-moderation/rules", body, reason);
    }

    public Map<String, Object> modifyAutoModerationRule(
            String guildId,
            String ruleId,
            Map<String, Object> body,
            String reason) {
        return requestObject("PATCH", "/guilds/" + guildId + "/auto-moderation/rules/" + ruleId, body, reason);
    }

    public void deleteAutoModerationRule(String guildId, String ruleId, String reason) {
        request("DELETE", "/guilds/" + guildId + "/auto-moderation/rules/" + ruleId, null, reason);
    }

    public Map<String, Object> getGuildAuditLog(String guildId) {
        return requestObject("GET", "/guilds/" + guildId + "/audit-logs", null, null);
    }

    public Map<String, Object> createStageInstance(
            String channelId,
            String topic,
            int privacyLevel,
            String reason) {
        Map<String, Object> body = VeiledJson.obj(
                "channel_id", channelId,
                "topic", topic,
                "privacy_level", privacyLevel);
        return requestObject("POST", "/stage-instances", body, reason);
    }

    public Map<String, Object> getStageInstance(String channelId) {
        return requestObject("GET", "/stage-instances/" + channelId, null, null);
    }

    public Map<String, Object> modifyStageInstance(
            String channelId,
            String topic,
            Integer privacyLevel,
            String reason) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (topic != null) {
            body.put("topic", topic);
        }
        if (privacyLevel != null) {
            body.put("privacy_level", privacyLevel);
        }
        return requestObject("PATCH", "/stage-instances/" + channelId, body, reason);
    }

    public void deleteStageInstance(String channelId, String reason) {
        request("DELETE", "/stage-instances/" + channelId, null, reason);
    }

    public Map<String, Object> createWebhook(
            String channelId,
            String name,
            String avatarDataUri,
            String reason) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        if (avatarDataUri != null) {
            body.put("avatar", avatarDataUri);
        }
        return requestObject("POST", "/channels/" + channelId + "/webhooks", body, reason);
    }

    public Map<String, Object> getWebhook(String webhookId) {
        return requestObject("GET", "/webhooks/" + webhookId, null, null);
    }

    public Map<String, Object> modifyWebhook(String webhookId, Map<String, Object> body, String reason) {
        return requestObject("PATCH", "/webhooks/" + webhookId, body, reason);
    }

    public void deleteWebhook(String webhookId, String reason) {
        request("DELETE", "/webhooks/" + webhookId, null, reason);
    }

    public Map<String, Object> executeWebhook(String webhookId, String webhookToken, Map<String, Object> body) {
        return requestObject("POST", "/webhooks/" + webhookId + "/" + webhookToken, body, null);
    }

    public List<Object> updateApplicationRoleConnectionMetadata(
            String applicationId,
            List<Map<String, Object>> records) {
        return requestArray(
                "PUT",
                "/applications/" + applicationId + "/role-connections/metadata",
                records,
                null);
    }

    public Map<String, Object> createTestEntitlement(
            String applicationId,
            String skuId,
            String ownerId,
            int ownerType) {
        Map<String, Object> body = VeiledJson.obj(
                "sku_id", skuId,
                "owner_id", ownerId,
                "owner_type", ownerType);
        return requestObject("POST", "/applications/" + applicationId + "/entitlements", body, null);
    }

    public void deleteTestEntitlement(String applicationId, String entitlementId) {
        request("DELETE", "/applications/" + applicationId + "/entitlements/" + entitlementId, null, null);
    }

    public Object request(String method, String path, Object jsonBody, String auditLogReason) {
        byte[] bodyBytes = jsonBody == null
                ? null
                : VeiledJson.stringify(jsonBody).getBytes(StandardCharsets.UTF_8);
        String contentType = bodyBytes != null ? "application/json" : null;
        return sendRaw(method, path, bodyBytes, contentType, auditLogReason);
    }

    public Map<String, Object> requestObject(String method, String path, Object jsonBody, String auditLogReason) {
        return asObject(request(method, path, jsonBody, auditLogReason));
    }

    public List<Object> requestArray(String method, String path, Object jsonBody, String auditLogReason) {
        return asArray(request(method, path, jsonBody, auditLogReason));
    }

    private Object sendRaw(
            String method,
            String path,
            byte[] bodyBytes,
            String contentType,
            String auditLogReason) {
        String normalizedPath = path.startsWith("/") ? path : "/" + path;
        URI uri = URI.create(baseUrl + normalizedPath);

        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(30))
                    .header("Authorization", "Bot " + token)
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "application/json");

            if (contentType != null) {
                reqBuilder.header("Content-Type", contentType);
            }
            if (auditLogReason != null && !auditLogReason.isBlank()) {
                String encoded = URLEncoder.encode(auditLogReason, StandardCharsets.UTF_8).replace("+", "%20");
                reqBuilder.header("X-Audit-Log-Reason", encoded);
            }

            HttpRequest.BodyPublisher publisher = bodyBytes == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofByteArray(bodyBytes);
            reqBuilder.method(method, publisher);

            HttpResponse<String> response;
            try {
                response = httpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("HTTP request interrupted: " + method + " " + path, e);
            } catch (IOException e) {
                throw new IllegalStateException("HTTP request failed: " + method + " " + path, e);
            }

            int status = response.statusCode();
            String respBody = response.body();

            if (status == 429 && attempt < maxRetries) {
                double retryAfterSec = extractRetryAfterSeconds(response, respBody);
                long sleepMs = Math.max(10L, (long) Math.ceil(retryAfterSec * 1000.0));
                try {
                    Thread.sleep(sleepMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Rate-limit backoff interrupted", e);
                }
                continue;
            }

            if (status == 204 || (status >= 200 && status < 300 && (respBody == null || respBody.isBlank()))) {
                return null;
            }

            if (status >= 200 && status < 300) {
                return VeiledJson.parse(respBody);
            }

            int errorCode = 0;
            String errorMessage = respBody != null ? respBody : ("HTTP " + status);
            if (respBody != null && !respBody.isBlank()) {
                try {
                    Object parsed = VeiledJson.parse(respBody);
                    if (parsed instanceof Map<?, ?> errMap) {
                        Object msgObj = errMap.get("message");
                        if (msgObj instanceof String s) {
                            errorMessage = s;
                        }
                        Object codeObj = errMap.get("code");
                        if (codeObj instanceof Number n) {
                            errorCode = n.intValue();
                        }
                    }
                } catch (RuntimeException ignored) {

                }
            }
            throw new VeiledApiException(status, errorCode, errorMessage, respBody);
        }

        throw new VeiledApiException(429, 0, "Exhausted rate-limit retries for " + method + " " + path, "");
    }

    private static double extractRetryAfterSeconds(HttpResponse<String> response, String respBody) {
        var headerVal = response.headers().firstValue("retry-after");
        if (headerVal.isPresent()) {
            try {
                return Double.parseDouble(headerVal.get().trim());
            } catch (NumberFormatException ignored) {

            }
        }
        if (respBody != null && !respBody.isBlank()) {
            try {
                Object parsed = VeiledJson.parse(respBody);
                if (parsed instanceof Map<?, ?> map && map.get("retry_after") instanceof Number n) {
                    return n.doubleValue();
                }
            } catch (RuntimeException ignored) {

            }
        }
        return 0.25;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asObject(Object value) {
        if (value == null) {
            return Map.of();
        }
        if (value instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        throw new IllegalStateException("Expected JSON object response, got: " + value.getClass().getSimpleName());
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asArray(Object value) {
        if (value == null) {
            return List.of();
        }
        if (value instanceof List<?> list) {
            return (List<Object>) list;
        }
        throw new IllegalStateException("Expected JSON array response, got: " + value.getClass().getSimpleName());
    }

    @Override
    public void close() {
        httpClient.close();
    }
}
