# Airclip LAN Protocol

## Transport

- Port: TCP `7878`
- Service: `_airclip._tcp`
- Discovery: Bonjour (macOS), NSD (Android)
- Framing: JSON text messages over WebSocket

## Auth Handshake

Version 2 requires both paired devices to prove possession of their X25519 private
keys. A peer pins the other device's public key from the pairing record; the key
presented in a handshake cannot change that record. A 32-byte random challenge
is base64 encoded for each side. `proof` is base64 of a libsodium `crypto_box`
frame (`nonce[24] || ciphertext || MAC[16]`) encrypted with the sender's secret
key and the pinned recipient public key. The plaintext transcript consists of
`airclip-auth-v2`, role, client device ID, server device ID, space ID, client
challenge and server challenge, encoded in that order as concatenated UTF-8
byte-length prefixes (`length:field`). The roles
are `client`, `server`, and `finish`. The client proof has an empty server
challenge. Any failed proof, key mismatch, wrong protocol version or untrusted
device closes the connection before sync messages are accepted.

Client → Server:
```json
{
  "type": "auth",
  "protocol": "2",
  "device_id": "...",
  "airclip_id": "...",
  "public_key": "base64",
  "challenge": "base64 (32 bytes)",
  "proof": "base64 crypto_box frame",
  "ssid": "optional"
}
```

Server → Client (success):
```json
{
  "type": "auth_ok",
  "protocol": "2",
  "device_id": "...",
  "public_key": "base64",
  "challenge": "base64 (32 bytes)",
  "proof": "base64 crypto_box frame",
  "ssid": "optional"
}
```

Client → Server, after verifying the server proof:
```json
{ "type": "auth_finish", "protocol": "2", "proof": "base64 crypto_box frame" }
```

The server registers the peer only after verifying `auth_finish`; the client
registers after sending it. A successful handshake creates a fresh session ID
`clientChallenge:serverChallenge`. Every later sync/control message is wrapped:
```json
{ "type": "secure", "box": "base64 crypto_box frame" }
```

The encrypted plaintext is JSON with `sid` (the session ID), `seq` (a decimal
string starting at `1` independently in each direction) and `body` (the original
JSON message as a string). Receivers require the current session ID and the next
sequence number; replayed, reordered, tampered or plaintext frames are rejected.
Version 1 peers cannot sync with version 2 peers; update both devices together.
Pairing messages remain separate from authenticated sync.

## Pairing Messages

### pair_probe
```json
{ "type": "pair_probe", "code": "123456" }
```
Response:
```json
{ "type": "pair_info", "device_id": "...", "device_name": "Mac mini", "public_key": "base64", "airclip_id": "..." }
```
or `{ "type": "pair_reject", "reason": "invalid_code" }`

### pair_request
```json
{
  "type": "pair_request",
  "code": "123456",
  "device_id": "...",
  "device_name": "Pixel",
  "platform": "android",
  "public_key": "base64",
  "airclip_id": "..."
}
```
Response:
```json
{
  "type": "pair_ok",
  "airclip_id": "...",
  "all_devices": [{ "device_id": "...", "device_name": "Mac mini", "public_key": "base64", "platform": "mac" }]
}
```
or `{ "type": "pair_reject", "reason": "invalid_code" }`

## Clip Message

```json
{
  "type": "clip",
  "ciphertext": "base64",
  "nonce": "base64",
  "ts": "1760000000000",
  "msg_id": "...",
  "from_device_id": "..."
}
```

Decrypted payload shape:
```json
{ "kindRaw": "text|url|code|color|email|image", "text": "...", "imageDataBase64": null }
```

Encryption: NaCl sealed box with recipient public key. `nonce` field is a sentinel for protocol shape compatibility only.

## History Backfill

Sent after the v2 handshake completes. Up to the local retained-history limit (currently 500 items) per peer.

```json
{
  "type": "history_clip",
  "ciphertext": "base64",
  "nonce": "base64",
  "ts": "1760000000000",
  "msg_id": "...",
  "from_device_id": "..."
}
```

Receiver merges into local history only. Never writes to system clipboard.

A connected peer can request another backfill without reconnecting:

```json
{ "type": "history_request" }
```

## History Mutations

Deletion state is persisted locally and replayed before history backfill when a peer reconnects.

```json
{ "type": "history_delete", "msg_id": "...", "from_device_id": "...", "ts": "1760000000000" }
```

`from_device_id` and `ts` let upgraded clients remove legacy live-sync copies that were assigned different IDs on each device.

```json
{ "type": "history_clear", "through_ms": "1760000000000" }
```

Receivers persist these tombstones so an offline device cannot restore deleted history during a later backfill.

## Heartbeat

Every 15 seconds while connected.

```json
{ "type": "heartbeat", "ts": "1760000000000", "ssid": "optional" }
```
Reply: `{ "type": "heartbeat_ack", "ts": "...", "ssid": "optional" }`

Refreshes `lastSeenMs` and device presence UI.

## File metadata validation

Transfer/cache identifiers must match `[A-Za-z0-9_-]{1,128}`. File sizes must be nonnegative and names must be nonempty without NUL characters. Both clients reject unsafe remote metadata; cache path access also validates persisted records. The secure frame authenticates transfer metadata in transit; locally cached transfer data still needs separate integrity testing.
