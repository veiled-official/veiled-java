# Changelog

All notable changes to `veiled-java` will be documented in this file.

## [1.0.0] - 2026-12-31

### Added
- **Zero-dependency Java 21 SDK** (`lol.veiled.sdk`) built entirely on JDK 21 standard APIs (`java.net.http.HttpClient`, `java.net.http.WebSocket`, `java.util.zip.Inflater`, `java.security.Signature` `"Ed25519"`).
- `VeiledRestClient`: Full Veiled REST API v10 coverage (users/@me, data URI avatars, guilds, channels, messages CRUD + multipart uploads, polls, application commands + permissions v2, members + `guilds.join` + `flags` + bulk-ban + prune, soundboard CRUD + float volume + send, AutoMod CRUD, audit logs, stage instances, webhooks CRUD + execute, role-connections metadata, test entitlements), automatic `429` `Retry-After` backoff, and `X-Audit-Log-Reason` header encoding.
- `VeiledGatewayClient`: Raw Gateway v10 WebSocket client with `zlib-stream` decompression, `HELLO`, `IDENTIFY`, `HEARTBEAT`/`HEARTBEAT_ACK`, `RESUME`, `REQUEST_GUILD_MEMBERS`, and `VOICE_STATE_UPDATE`.
- `VeiledInteractionVerifier`: Native JDK 21 Ed25519 verifier for `X-Signature-Ed25519` + `X-Signature-Timestamp` + raw HTTP body.
- `compat.VeiledJdaCompat`: Zero-code-change JDA / OkHttp URL rewriter (`discord.com/api/v10` -> `api.veiled.lol/api/v10`, `gateway.discord.gg` -> `gateway.veiled.lol`, `cdn.discordapp.com` -> `cdn.veiled.lol`).
- `VeiledJson`: Minimal RFC 8259 JSON parser and serializer with zero external dependencies.
- Open-source Reference Bot (`examples/reference-bot/ReferenceBot.java`).
- Full Unit, JDA Compat, Ed25519, and Live Loopback Conformance test suite (`VeiledConformanceTest`).
