# Sync and performance audit — 5 November 2026

Scope: Mac and Android clipboard capture, reconnect/backfill, image handling, history storage, and preview memory. This audit deliberately makes no visual or interaction-design changes.

## Evidence before the fix

- Android logcat contained two `OutOfMemoryError` crashes during `SyncEngine.pushHistoryToPeer`, with failed allocations of 39.9 MB and 53.3 MB against a 256 MB heap. Multiple in-flight history images were being read, Base64-encoded, encrypted, serialized, and queued without backpressure.
- Android `dumpsys gfxinfo` reported 28 janky frames in 63 frames (44.44%), p90 200 ms, p95 350 ms. This is a short sample, not a long-session benchmark.
- A Mac process sample placed 935 of 972 sampled main-thread stacks under `PeerConnection.pushHistoryToPeer`, including image conversion/encoding. The measured physical footprint was 625.8 MB, with a reported 1.1 GB peak. These are observations of the previously installed build, not results from the new code.
- Android called its foreground clipboard capture on window focus. That read the *current* system clipboard and sent it as a new copy, even when the item was already in history. Reconnect/focus also caused redundant full-history work. This explains the two old items appearing again as “just now” after opening the app; it does not imply two genuine new copy events.

## Fixed in source

1. Foreground clipboard reads now check existing history before broadcasting. A focus event no longer restarts the LAN service or requests an entire history exchange. Explicit manual sends remain available.
2. Per-peer history pushes are coalesced and rate-limited. A disconnected peer stops the Android send loop. Mac encodes/encrypts a single item on a utility task, then waits for that frame to be sent before processing the next.
3. Historical images larger than 2 MiB, missing images, and inbound wire messages over 8 MiB are not expanded/parsed into large in-memory JSON payloads. This is a safety limit, **not** a full large-image transfer solution: those historical images need a chunked transfer protocol to backfill after reconnect.
4. Android image validation reads dimensions only, instead of allocating a full bitmap. Its preview bitmap cache is now bounded by approximately 16 MiB of bitmap allocations rather than 24 potentially full-size images. The share-text reader stops at its 256 KiB limit instead of reading the entire stream first.
5. Android history deduplication uses indexed lookups for ordinary items. An unchanged merge no longer rewrites the entire DataStore JSON document. Loading history no longer scans/prunes all persisted image files. An oversized/corrupt history value is retained and reported instead of silently erased; explicit Clear History can still recover.
6. Mac startup no longer performs a full persisted-history duplicate collapse, which compared image payloads on the main actor. Normal new-item deduplication remains in place.

## Remaining engineering risks

| Priority | Path | Why it matters | Recommended next step |
| --- | --- | --- | --- |
| High | Live image send and Android share intent | Android still reads entire shared images and Base64-encodes them; Mac live broadcast can also encode large images on the main actor. Large live images may still spike memory, and the 8 MiB wire guard can reject them. | Design one chunked/streamed image transfer format shared by Mac and Android, with on-disk receive, per-transfer limits, and an interop test. Do not simply drop or downsample user images. |
| High | Android DataStore history JSON | Each changed clip still serializes and writes the retained list. The 16 million-character guard protects existing data but cannot make the architecture scale. | Move clip metadata to Room/SQLite with indexed IDs and incremental upserts; migrate existing DataStore history transactionally. Keep image bytes in files. |
| Medium | Mac SwiftData image history | The model stores image `Data` with clip metadata. Per-item fetching reduces transient processing memory, but SwiftData may cache loaded blobs. | Store image payloads as separately managed files or external storage, then profile long-session memory before choosing the migration. |
| Medium | Android preview decoding | The cache is bounded, but opening an image still decodes its full-resolution bitmap before display. | Add a sampled preview decode matched to display bounds, while retaining original bytes for Copy/transfer. This can change perceived sharpness, so obtain design approval before implementation. |
| Medium | Reconnect behavior | A 30-second per-connection cooldown prevents repeat floods. It is an operational guard, not a replacement for a resumable history cursor. | Add an acknowledged history cursor/delta protocol and test interruption/reconnect with 500 mixed clips. |

## Verification and release gate

- Android `:app:testDebugUnitTest --offline` passed, including new foreground/cooldown/bounded-read tests. New tests were first run red, then green.
- Mac Debug `xcodebuild` passed; history-push policy, peer-authentication, and history-mutation checks passed.
- `git diff --check` passed.
- No rebuilt app has been installed or reprofiled in a real cross-device session. The existing installed build's 1.1 GB peak must not be presented as a post-fix measurement. Before release, install both builds, reproduce copy/reconnect with mixed images/files, and record memory, frame timing, and duplicate/new-item counts.
