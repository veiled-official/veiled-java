package lol.veiled.sdk;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

public final class VeiledGatewayClient implements AutoCloseable {

    public static final String DEFAULT_GATEWAY_URL =
            "wss://gateway.veiled.lol/?v=10&encoding=json&compress=zlib-stream";

    public static final int OP_DISPATCH = 0;
    public static final int OP_HEARTBEAT = 1;
    public static final int OP_IDENTIFY = 2;
    public static final int OP_VOICE_STATE_UPDATE = 4;
    public static final int OP_RESUME = 6;
    public static final int OP_RECONNECT = 7;
    public static final int OP_REQUEST_GUILD_MEMBERS = 8;
    public static final int OP_INVALID_SESSION = 9;
    public static final int OP_HELLO = 10;
    public static final int OP_HEARTBEAT_ACK = 11;

    private final String token;
    private final String gatewayUrl;
    private final int intents;
    private final HttpClient httpClient;
    private final ScheduledExecutorService scheduler;

    private final List<BiConsumer<String, Map<String, Object>>> dispatchListeners = new CopyOnWriteArrayList<>();
    private final List<Runnable> heartbeatAckListeners = new CopyOnWriteArrayList<>();

    private final AtomicReference<WebSocket> webSocketRef = new AtomicReference<>();
    private final AtomicReference<ScheduledFuture<?>> heartbeatTaskRef = new AtomicReference<>();
    private final AtomicLong sequenceRef = new AtomicLong(-1L);
    private final AtomicReference<String> sessionIdRef = new AtomicReference<>();
    private final AtomicReference<String> resumeGatewayUrlRef = new AtomicReference<>();
    private final AtomicLong heartbeatIntervalMsRef = new AtomicLong(0L);
    private final AtomicBoolean resumeOnHello = new AtomicBoolean();
    private final AtomicInteger heartbeatAckCount = new AtomicInteger(0);

    private final Object inflaterLock = new Object();
    private final Inflater inflater = new Inflater();

    public VeiledGatewayClient(String token, int intents) {
        this(token, DEFAULT_GATEWAY_URL, intents);
    }

    public VeiledGatewayClient(String token, String gatewayUrl, int intents) {
        this.token = Objects.requireNonNull(token, "token must not be null");
        this.gatewayUrl = Objects.requireNonNull(gatewayUrl, "gatewayUrl must not be null");
        this.intents = intents;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(30))
                .build();
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "veiled-gateway-heartbeat");
            t.setDaemon(true);
            return t;
        });
    }

    public void onDispatch(BiConsumer<String, Map<String, Object>> listener) {
        dispatchListeners.add(Objects.requireNonNull(listener, "listener must not be null"));
    }

    public void onHeartbeatAck(Runnable listener) {
        heartbeatAckListeners.add(Objects.requireNonNull(listener, "listener must not be null"));
    }

    public CompletableFuture<WebSocket> connect() {
        return httpClient.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(30))
                .buildAsync(URI.create(gatewayUrl), new GatewayListener())
                .thenApply(ws -> {
                    webSocketRef.set(ws);
                    return ws;
                });
    }

    public CompletableFuture<WebSocket> connectResuming(String sessionId, long sequence) {
        if (sessionId == null || sessionId.isBlank() || sequence < 0) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Valid session and sequence required"));
        }
        if (webSocketRef.get() != null || !resumeOnHello.compareAndSet(false, true)) {
            return CompletableFuture.failedFuture(new IllegalStateException("Gateway is already connecting or connected"));
        }
        sessionIdRef.set(sessionId);
        sequenceRef.set(sequence);
        return connect().whenComplete((socket, error) -> {
            if (error != null) resumeOnHello.set(false);
        });
    }

    public CompletableFuture<WebSocket> sendIdentify() {
        Map<String, Object> properties = VeiledJson.obj(
                "os", System.getProperty("os.name", "java"),
                "browser", "veiled-java",
                "device", "veiled-java");
        Map<String, Object> data = VeiledJson.obj(
                "token", token,
                "intents", intents,
                "properties", properties);
        return sendGatewayPayload(OP_IDENTIFY, data);
    }

    public CompletableFuture<WebSocket> sendHeartbeat() {
        long seq = sequenceRef.get();
        Object d = seq >= 0 ? seq : null;
        return sendGatewayPayload(OP_HEARTBEAT, d);
    }

    public CompletableFuture<WebSocket> sendResume(String sessionId, long sequence) {
        Map<String, Object> data = VeiledJson.obj(
                "token", token,
                "session_id", sessionId,
                "seq", sequence);
        return sendGatewayPayload(OP_RESUME, data);
    }

    public CompletableFuture<WebSocket> requestGuildMembers(String guildId, String query, int limit) {
        Map<String, Object> data = VeiledJson.obj(
                "guild_id", guildId,
                "query", query == null ? "" : query,
                "limit", limit);
        return sendGatewayPayload(OP_REQUEST_GUILD_MEMBERS, data);
    }

    public CompletableFuture<WebSocket> updateVoiceState(
            String guildId,
            String channelId,
            boolean selfMute,
            boolean selfDeaf) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("guild_id", guildId);
        data.put("channel_id", channelId);
        data.put("self_mute", selfMute);
        data.put("self_deaf", selfDeaf);
        return sendGatewayPayload(OP_VOICE_STATE_UPDATE, data);
    }

    public long getSequence() {
        return sequenceRef.get();
    }

    public String getSessionId() {
        return sessionIdRef.get();
    }

    public String getResumeGatewayUrl() {
        return resumeGatewayUrlRef.get();
    }

    public long getHeartbeatIntervalMs() {
        return heartbeatIntervalMsRef.get();
    }

    public int getHeartbeatAckCount() {
        return heartbeatAckCount.get();
    }

    private CompletableFuture<WebSocket> sendGatewayPayload(int op, Object data) {
        WebSocket ws = webSocketRef.get();
        if (ws == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Gateway WebSocket is not connected"));
        }
        Map<String, Object> frame = new LinkedHashMap<>();
        frame.put("op", op);
        frame.put("d", data);
        String json = VeiledJson.stringify(frame);
        return ws.sendText(json, true);
    }

    private void handleJsonPayload(String json) {
        Map<String, Object> payload = VeiledJson.parseObject(json);
        int op = payload.get("op") instanceof Number n ? n.intValue() : -1;
        if (payload.get("s") instanceof Number seqNum) {
            sequenceRef.set(seqNum.longValue());
        }

        switch (op) {
            case OP_HELLO -> {
                if (payload.get("d") instanceof Map<?, ?> dMap && dMap.get("heartbeat_interval") instanceof Number interval) {
                    long intervalMs = interval.longValue();
                    heartbeatIntervalMsRef.set(intervalMs);
                    startHeartbeatTimer(intervalMs);
                }
                if (resumeOnHello.getAndSet(false)) {
                    sendResume(sessionIdRef.get(), sequenceRef.get());
                } else {
                    sendIdentify();
                }
            }
            case OP_HEARTBEAT -> sendHeartbeat();
            case OP_HEARTBEAT_ACK -> {
                heartbeatAckCount.incrementAndGet();
                for (Runnable listener : heartbeatAckListeners) {
                    listener.run();
                }
            }
            case OP_DISPATCH -> {
                String eventName = payload.get("t") instanceof String t ? t : "";
                Map<String, Object> data = asMap(payload.get("d"));
                if ("READY".equals(eventName)) {
                    if (data.get("session_id") instanceof String sid) {
                        sessionIdRef.set(sid);
                    }
                    if (data.get("resume_gateway_url") instanceof String url) {
                        resumeGatewayUrlRef.set(url);
                    }
                }
                for (BiConsumer<String, Map<String, Object>> listener : dispatchListeners) {
                    listener.accept(eventName, data);
                }
            }
            default -> {

            }
        }
    }

    private void startHeartbeatTimer(long intervalMs) {
        if (intervalMs <= 0) {
            return;
        }
        ScheduledFuture<?> prev = heartbeatTaskRef.getAndSet(
                scheduler.scheduleAtFixedRate(
                        () -> {
                            try {
                                sendHeartbeat();
                            } catch (RuntimeException ignored) {

                            }
                        },
                        intervalMs,
                        intervalMs,
                        TimeUnit.MILLISECONDS));
        if (prev != null) {
            prev.cancel(false);
        }
    }

    private String decompressZlibStream(byte[] compressed) throws DataFormatException {
        synchronized (inflaterLock) {
            inflater.setInput(compressed);
            ByteArrayOutputStream out = new ByteArrayOutputStream(compressed.length * 2);
            byte[] buffer = new byte[4096];
            while (!inflater.needsInput()) {
                int count = inflater.inflate(buffer);
                if (count > 0) {
                    out.write(buffer, 0, count);
                } else if (inflater.finished() || inflater.needsDictionary()) {
                    break;
                } else {
                    break;
                }
            }
            return out.toString(StandardCharsets.UTF_8);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object obj) {
        if (obj instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        return Map.of();
    }

    @Override
    public void close() {
        ScheduledFuture<?> task = heartbeatTaskRef.getAndSet(null);
        if (task != null) {
            task.cancel(false);
        }
        WebSocket ws = webSocketRef.getAndSet(null);
        if (ws != null) {
            try {
                ws.sendClose(WebSocket.NORMAL_CLOSURE, "closing").get(2, TimeUnit.SECONDS);
            } catch (Exception ignored) {
                ws.abort();
            }
        }
        scheduler.shutdownNow();
        synchronized (inflaterLock) {
            inflater.end();
        }
        httpClient.close();
    }

    private final class GatewayListener implements WebSocket.Listener {
        private final StringBuilder textBuffer = new StringBuilder();
        private final ByteArrayOutputStream binaryBuffer = new ByteArrayOutputStream();

        @Override
        public void onOpen(WebSocket webSocket) {
            webSocketRef.set(webSocket);
            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            textBuffer.append(data);
            if (last) {
                String message = textBuffer.toString();
                textBuffer.setLength(0);
                handleJsonPayload(message);
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
            byte[] chunk = new byte[data.remaining()];
            data.get(chunk);
            binaryBuffer.write(chunk, 0, chunk.length);
            if (last) {
                byte[] bytes = binaryBuffer.toByteArray();
                binaryBuffer.reset();

                if (bytes.length > 0) {
                    try {
                        String json = decompressZlibStream(bytes);
                        if (!json.isBlank()) {
                            handleJsonPayload(json);
                        }
                    } catch (DataFormatException e) {
                        throw new IllegalStateException("Failed to inflate zlib-stream Gateway payload", e);
                    }
                }
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            ScheduledFuture<?> task = heartbeatTaskRef.getAndSet(null);
            if (task != null) {
                task.cancel(false);
            }
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            ScheduledFuture<?> task = heartbeatTaskRef.getAndSet(null);
            if (task != null) {
                task.cancel(false);
            }
        }
    }
}
