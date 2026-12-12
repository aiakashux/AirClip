using System.Globalization;
using System.Security.Cryptography;
using System.Text.Json;

namespace Airclip.Protocol;

/// <summary>
/// One authenticated connection. Create only after the v2 handshake completes.
/// The transport must serialize Encode + socket send together, not just Encode.
/// A rejected inbound frame permanently invalidates this channel.
/// </summary>
public sealed class SecurePeerChannel : IDisposable
{
    private readonly string sessionId;
    private readonly byte[] peerPublicKey;
    private readonly byte[] ownSecretKey;
    private readonly object gate = new();
    private long sent, received;
    private bool failed, disposed;

    public SecurePeerChannel(string clientChallenge, string serverChallenge, byte[] peerPublicKey, byte[] ownSecretKey)
    {
        if (!PeerAuthProtocol.IsValidChallenge(clientChallenge) || !PeerAuthProtocol.IsValidChallenge(serverChallenge))
            throw new ArgumentException("Invalid session challenges.");
        if (peerPublicKey.Length != 32 || ownSecretKey.Length != 32)
            throw new ArgumentException("Invalid session keys.");
        sessionId = clientChallenge + ":" + serverChallenge;
        this.peerPublicKey = (byte[])peerPublicKey.Clone();
        this.ownSecretKey = (byte[])ownSecretKey.Clone();
    }

    public byte[] Encode(string body)
    {
        lock (gate)
        {
            EnsureActive();
            var next = checked(sent + 1);
            var plaintext = JsonSerializer.SerializeToUtf8Bytes(new Dictionary<string, string>
            {
                ["sid"] = sessionId, ["seq"] = next.ToString(CultureInfo.InvariantCulture), ["body"] = body
            });
            try
            {
                if (plaintext.Length > PeerAuthProtocol.MaxWireMessageBytes)
                    throw new InvalidOperationException("Message is too large.");
                var box = SodiumCrypto.SealAuthenticated(plaintext, peerPublicKey, ownSecretKey);
                var frame = JsonSerializer.SerializeToUtf8Bytes(new { type = "secure", box = Convert.ToBase64String(box) });
                if (frame.Length > PeerAuthProtocol.MaxWireMessageBytes)
                    throw new InvalidOperationException("Message is too large.");
                sent = next;
                return frame;
            }
            finally { CryptographicOperations.ZeroMemory(plaintext); }
        }
    }

    public string Decode(byte[] frame)
    {
        lock (gate)
        {
            EnsureActive();
            try
            {
                if (frame.Length > PeerAuthProtocol.MaxWireMessageBytes) throw new CryptographicException();
                using var outer = JsonDocument.Parse(frame);
                if (GetString(outer.RootElement, "type") != "secure") throw new CryptographicException();
                var plaintext = SodiumCrypto.OpenAuthenticated(
                    Convert.FromBase64String(GetString(outer.RootElement, "box")), peerPublicKey, ownSecretKey);
                try
                {
                    using var inner = JsonDocument.Parse(plaintext);
                    var next = checked(received + 1);
                    if (GetString(inner.RootElement, "sid") != sessionId ||
                        GetString(inner.RootElement, "seq") != next.ToString(CultureInfo.InvariantCulture))
                        throw new CryptographicException();
                    var body = GetString(inner.RootElement, "body");
                    received = next;
                    return body;
                }
                finally { CryptographicOperations.ZeroMemory(plaintext); }
            }
            catch (Exception error) when (error is JsonException or FormatException or InvalidOperationException
                or CryptographicException or OverflowException)
            {
                failed = true;
                // Do not attach parser exceptions: they can contain decrypted peer data.
                throw new CryptographicException("Peer frame rejected; reconnect required.");
            }
        }
    }

    private static string GetString(JsonElement element, string name)
    {
        if (element.ValueKind != JsonValueKind.Object) throw new CryptographicException();
        var matches = element.EnumerateObject().Where(p => p.Name == name).ToArray();
        if (matches.Length != 1 || matches[0].Value.ValueKind != JsonValueKind.String)
            throw new CryptographicException();
        return matches[0].Value.GetString()!;
    }

    private void EnsureActive()
    {
        ObjectDisposedException.ThrowIf(disposed, this);
        if (failed) throw new CryptographicException("Peer channel is no longer valid.");
    }

    public void Dispose()
    {
        lock (gate)
        {
            CryptographicOperations.ZeroMemory(ownSecretKey);
            disposed = true;
        }
    }
}
