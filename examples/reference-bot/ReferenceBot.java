import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import lol.veiled.sdk.VeiledGatewayClient;
import lol.veiled.sdk.VeiledInteractionVerifier;
import lol.veiled.sdk.VeiledJson;
import lol.veiled.sdk.VeiledRestClient;

public final class ReferenceBot {

    private static final int DEFAULT_INTENTS = (1 << 0) | (1 << 9) | (1 << 15);

    private ReferenceBot() {
    }

    public static void main(String[] args) throws Exception {
        String token = System.getenv("VEILED_BOT_TOKEN");
        if (token == null || token.isBlank()) {
            System.err.println("Set VEILED_BOT_TOKEN to run the Veiled Reference Bot.");
            System.exit(1);
        }

        String apiBase = envOrDefault("VEILED_API_BASE", VeiledRestClient.DEFAULT_BASE_URL);
        String gatewayUrl = envOrDefault("VEILED_GATEWAY_URL", VeiledGatewayClient.DEFAULT_GATEWAY_URL);
        String publicKeyHex = System.getenv("VEILED_PUBLIC_KEY");

        if (publicKeyHex != null && !publicKeyHex.isBlank()) {
            VeiledInteractionVerifier verifier = new VeiledInteractionVerifier(publicKeyHex);
            System.out.println("Initialized Ed25519 interaction verifier: " + verifier.getClass().getSimpleName());
        }

        try (VeiledRestClient rest = new VeiledRestClient(token, apiBase);
             VeiledGatewayClient gateway = new VeiledGatewayClient(token, gatewayUrl, DEFAULT_INTENTS)) {

            Map<String, Object> me = rest.getCurrentUser();
            String appId = String.valueOf(me.get("id"));
            System.out.println("Authenticated as " + me.get("username") + " (id=" + appId + ")");

            rest.bulkOverwriteGlobalCommands(appId, List.of(
                    VeiledJson.obj(
                            "name", "ping",
                            "description", "Check Veiled bot latency")));
            System.out.println("Registered /ping slash command.");

            CountDownLatch shutdown = new CountDownLatch(1);
            Runtime.getRuntime().addShutdownHook(new Thread(shutdown::countDown, "veiled-shutdown"));

            gateway.onDispatch((event, data) -> {
                switch (event) {
                    case "READY" -> System.out.println("Gateway READY (session=" + data.get("session_id") + ")");
                    case "MESSAGE_CREATE" -> handleMessageCreate(rest, data);
                    default -> {

                    }
                }
            });

            gateway.onHeartbeatAck(() -> System.out.println("Gateway HEARTBEAT_ACK #" + gateway.getHeartbeatAckCount()));

            gateway.connect().join();
            System.out.println("Connected to Veiled Gateway. Press Ctrl+C to exit.");
            shutdown.await();
        }
    }

    private static void handleMessageCreate(VeiledRestClient rest, Map<String, Object> data) {
        Object contentObj = data.get("content");
        Object channelIdObj = data.get("channel_id");
        if (!(contentObj instanceof String content) || !(channelIdObj instanceof String channelId)) {
            return;
        }
        if ("!ping".equalsIgnoreCase(content.trim())) {
            rest.createMessage(channelId, "Pong from Veiled Java 21 SDK!");
        }
    }

    private static String envOrDefault(String name, String fallback) {
        String value = System.getenv(name);
        return (value == null || value.isBlank()) ? fallback : value;
    }
}
