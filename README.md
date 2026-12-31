# veiled-java

[![CI](https://github.com/veiled-official/veiled-java/actions/workflows/ci.yml/badge.svg)](https://github.com/veiled-official/veiled-java/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

Official **zero-dependency Java 21 SDK** for the [Veiled](https://veiled.lol) Bot API v10 and Raw Gateway v10.

Built exclusively on the JDK 21 standard library (`java.net.http.HttpClient`, `java.net.http.WebSocket`, `java.util.zip.Inflater`, `java.security.Signature("Ed25519")`). No Jackson, no Netty, no OkHttp, no BouncyCastle required.

## Installation (Maven)

```xml
<dependency>
    <groupId>lol.veiled</groupId>
    <artifactId>veiled-java</artifactId>
    <version>1.0.0</version>
</dependency>
```

## Quickstart

### REST API v10

```java
import lol.veiled.sdk.VeiledRestClient;

try (VeiledRestClient rest = new VeiledRestClient(System.getenv("VEILED_BOT_TOKEN"))) {
    var me = rest.getCurrentUser();
    System.out.println("Logged in as " + me.get("username"));

    rest.createMessage("400001", "Hello from veiled-java!");
}
```

### Raw Gateway v10 (`zlib-stream`)

```java
import lol.veiled.sdk.VeiledGatewayClient;

int intents = (1 << 0) | (1 << 9) | (1 << 15);
try (VeiledGatewayClient gw = new VeiledGatewayClient(System.getenv("VEILED_BOT_TOKEN"), intents)) {
    gw.onDispatch((event, data) -> System.out.println(event + ": " + data));
    gw.connect().join();
}
```

### Ed25519 Interaction Verification

```java
import lol.veiled.sdk.VeiledInteractionVerifier;

VeiledInteractionVerifier verifier = new VeiledInteractionVerifier(publicKeyHex);
boolean valid = verifier.verify(signatureHeader, timestampHeader, rawRequestBody);
```

### Zero-Code-Change JDA Migration (`VeiledJdaCompat`)

Drop a one-line OkHttp interceptor into your existing JDA bot to point REST, Gateway, and CDN traffic at Veiled:

```java
import lol.veiled.sdk.compat.VeiledJdaCompat;

OkHttpClient.Builder httpBuilder = new OkHttpClient.Builder()
    .addInterceptor(chain -> {
        var req = chain.request();
        var rewritten = VeiledJdaCompat.rewriteUrl(req.url().toString());
        return chain.proceed(req.newBuilder().url(rewritten).build());
    });

JDABuilder.createDefault(token)
    .setHttpClientBuilder(httpBuilder)
    .build();
```

## Build & Verify with `javac` (Zero Tooling Dependencies)

```bash
mkdir -p target/classes target/test-classes target/example-classes
javac -Xlint:all -Werror --release 21 -d target/classes $(find src/main/java -name '*.java')
javac -Xlint:all -Werror --release 21 -cp target/classes -d target/test-classes $(find src/test/java -name '*.java')
javac -Xlint:all -Werror --release 21 -cp target/classes -d target/example-classes examples/reference-bot/ReferenceBot.java

# Run unit + compat + Ed25519 + live loopback conformance suite:
java -cp target/classes:target/test-classes lol.veiled.sdk.VeiledConformanceTest
```

## License

MIT — see [LICENSE](LICENSE).
