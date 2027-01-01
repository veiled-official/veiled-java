package lol.veiled.sdk.compat;

import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.function.UnaryOperator;

public final class VeiledJdaCompat {

    public static final String VEILED_API_BASE = "https://api.veiled.lol/api/v10";

    public static final String VEILED_GATEWAY_URL = "wss://gateway.veiled.lol";

    public static final String VEILED_CDN_BASE = "https://cdn.veiled.lol";

    private static final List<String> DISCORD_API_V10_PREFIXES = List.of(
            "https://discord.com/api/v10",
            "https://discordapp.com/api/v10",
            "https://canary.discord.com/api/v10",
            "https://ptb.discord.com/api/v10"
    );

    private static final List<String> DISCORD_API_UNVERSIONED_PREFIXES = List.of(
            "https://discord.com/api",
            "https://discordapp.com/api",
            "https://canary.discord.com/api",
            "https://ptb.discord.com/api"
    );

    private static final List<String> DISCORD_GATEWAY_PREFIXES = List.of(
            "wss://gateway.discord.gg",
            "wss://gateway-us-east1-b.discord.gg",
            "wss://gateway-us-east1-c.discord.gg",
            "wss://gateway-us-east1-d.discord.gg"
    );

    private static final List<String> DISCORD_CDN_PREFIXES = List.of(
            "https://cdn.discordapp.com",
            "https://media.discordapp.net"
    );

    private final String apiBase;
    private final String gatewayBase;
    private final String cdnBase;

    public VeiledJdaCompat() {
        this(VEILED_API_BASE, VEILED_GATEWAY_URL, VEILED_CDN_BASE);
    }

    public VeiledJdaCompat(String apiBase, String gatewayBase, String cdnBase) {
        this.apiBase = stripTrailingSlash(Objects.requireNonNull(apiBase, "apiBase must not be null"));
        this.gatewayBase = stripTrailingSlash(Objects.requireNonNull(gatewayBase, "gatewayBase must not be null"));
        this.cdnBase = stripTrailingSlash(Objects.requireNonNull(cdnBase, "cdnBase must not be null"));
    }

    public static String rewriteUrl(String url) {
        return DEFAULT_INSTANCE.rewrite(url);
    }

    public static URI rewriteUri(URI uri) {
        Objects.requireNonNull(uri, "uri must not be null");
        return URI.create(rewriteUrl(uri.toString()));
    }

    public static UnaryOperator<String> urlRewriter() {
        return VeiledJdaCompat::rewriteUrl;
    }

    public String rewrite(String url) {
        if (url == null || url.isEmpty()) {
            return url;
        }
        for (String prefix : DISCORD_API_V10_PREFIXES) {
            if (matchesPrefix(url, prefix)) {
                return apiBase + url.substring(prefix.length());
            }
        }
        for (String prefix : DISCORD_API_UNVERSIONED_PREFIXES) {
            if (matchesPrefix(url, prefix)) {
                String suffix = url.substring(prefix.length());
                if (suffix.startsWith("/v")) {
                    int idx = 2;
                    while (idx < suffix.length() && Character.isDigit(suffix.charAt(idx))) {
                        idx++;
                    }
                    if (idx > 2 && (idx == suffix.length() || suffix.charAt(idx) == '/' || suffix.charAt(idx) == '?' || suffix.charAt(idx) == '#')) {
                        return apiBase + suffix.substring(idx);
                    }
                }
                return apiBase + suffix;
            }
        }
        for (String prefix : DISCORD_GATEWAY_PREFIXES) {
            if (matchesPrefix(url, prefix)) {
                return gatewayBase + url.substring(prefix.length());
            }
        }
        for (String prefix : DISCORD_CDN_PREFIXES) {
            if (matchesPrefix(url, prefix)) {
                return cdnBase + url.substring(prefix.length());
            }
        }
        return url;
    }

    public URI rewrite(URI uri) {
        Objects.requireNonNull(uri, "uri must not be null");
        return URI.create(rewrite(uri.toString()));
    }

    public UnaryOperator<String> asOperator() {
        return this::rewrite;
    }

    public String getApiBase() {
        return apiBase;
    }

    public String getGatewayBase() {
        return gatewayBase;
    }

    public String getCdnBase() {
        return cdnBase;
    }

    private static boolean matchesPrefix(String url, String prefix) {
        if (!url.startsWith(prefix)) {
            return false;
        }
        if (url.length() == prefix.length()) {
            return true;
        }
        char boundary = url.charAt(prefix.length());
        return boundary == '/' || boundary == '?' || boundary == '#';
    }

    private static String stripTrailingSlash(String s) {
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == '/') {
            end--;
        }
        return s.substring(0, end);
    }

    private static final VeiledJdaCompat DEFAULT_INSTANCE = new VeiledJdaCompat();
}
