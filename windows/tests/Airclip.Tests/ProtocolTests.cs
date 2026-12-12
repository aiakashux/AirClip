using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using Airclip.Protocol;
using Xunit;

namespace Airclip.Tests;

public sealed class ProtocolTests
{
    private static readonly Dictionary<string, string> Fixture = JsonSerializer.Deserialize<Dictionary<string, string>>(
        File.ReadAllText(Path.Combine(AppContext.BaseDirectory, "Fixtures", "peer-v2.json")))!;
    private static byte[] Bytes(string key) => Convert.FromBase64String(Fixture[key]);
    private static SecurePeerChannel Alice(string? serverChallenge = null) => new(
        Fixture["clientChallenge"], serverChallenge ?? Fixture["serverChallenge"], Bytes("bobPublicKey"), Bytes("aliceSecretKey"));
    private static SecurePeerChannel Bob() => new(
        Fixture["clientChallenge"], Fixture["serverChallenge"], Bytes("alicePublicKey"), Bytes("bobSecretKey"));

    [Fact]
    public void TranscriptMatchesIndependentUtf8Fixture()
    {
        Assert.Equal(Fixture["clientTranscript"], PeerAuthProtocol.Transcript("client", Fixture["clientId"],
            Fixture["serverId"], Fixture["spaceId"], Fixture["clientChallenge"], ""));
    }

    [Fact]
    public void OpensIndependentAuthenticatedAndSealedBoxes()
    {
        Assert.Equal(Fixture["clientTranscript"], Encoding.UTF8.GetString(SodiumCrypto.OpenAuthenticated(
            Bytes("authenticatedBox"), Bytes("alicePublicKey"), Bytes("bobSecretKey"))));
        Assert.Equal(Fixture["payload"], Encoding.UTF8.GetString(SodiumCrypto.OpenAnonymous(
            Bytes("sealedBox"), Bytes("bobPublicKey"), Bytes("bobSecretKey"))));
    }

    [Fact]
    public void CryptoRoundTripsAndUsesFreshNonces()
    {
        var payload = Encoding.UTF8.GetBytes(Fixture["payload"]);
        var first = SodiumCrypto.SealAuthenticated(payload, Bytes("bobPublicKey"), Bytes("aliceSecretKey"));
        var second = SodiumCrypto.SealAuthenticated(payload, Bytes("bobPublicKey"), Bytes("aliceSecretKey"));
        Assert.False(first.AsSpan(0, 24).SequenceEqual(second.AsSpan(0, 24)));
        Assert.Equal(payload, SodiumCrypto.OpenAuthenticated(first, Bytes("alicePublicKey"), Bytes("bobSecretKey")));
        var sealedBox = SodiumCrypto.SealAnonymous(payload, Bytes("bobPublicKey"));
        Assert.Equal(payload, SodiumCrypto.OpenAnonymous(sealedBox, Bytes("bobPublicKey"), Bytes("bobSecretKey")));
    }

    [Fact]
    public void WrongKeysAndTamperingAreRejected()
    {
        var frame = Bytes("authenticatedBox");
        frame[^1] ^= 1;
        Assert.Throws<CryptographicException>(() => SodiumCrypto.OpenAuthenticated(frame, Bytes("alicePublicKey"), Bytes("bobSecretKey")));
        Assert.Throws<CryptographicException>(() => SodiumCrypto.OpenAuthenticated(Bytes("authenticatedBox"), Bytes("bobPublicKey"), Bytes("bobSecretKey")));
        Assert.Throws<CryptographicException>(() => SodiumCrypto.OpenAnonymous(Bytes("sealedBox"), Bytes("alicePublicKey"), Bytes("aliceSecretKey")));
    }

    [Fact]
    public void SessionCountersAreIndependentInEachDirection()
    {
        using var alice = Alice();
        using var bob = Bob();
        Assert.Equal(Fixture["payload"], bob.Decode(alice.Encode(Fixture["payload"])));
        Assert.Equal("{\"type\":\"heartbeat_ack\"}", alice.Decode(bob.Encode("{\"type\":\"heartbeat_ack\"}")));
        Assert.Equal("{}", bob.Decode(alice.Encode("{}")));
    }

    [Fact]
    public void ReplayPermanentlyInvalidatesSession()
    {
        using var alice = Alice();
        using var bob = Bob();
        var first = alice.Encode("{}");
        bob.Decode(first);
        Assert.Throws<CryptographicException>(() => bob.Decode(first));
        Assert.Throws<CryptographicException>(() => bob.Decode(alice.Encode("{}")));
    }

    [Fact]
    public void OutOfOrderAndOldSessionMessagesAreRejected()
    {
        using var alice = Alice();
        using var bob = Bob();
        alice.Encode("{}");
        Assert.Throws<CryptographicException>(() => bob.Decode(alice.Encode("{}")));
        using var freshBob = Bob();
        using var oldAlice = Alice(PeerAuthProtocol.CreateChallenge());
        Assert.Throws<CryptographicException>(() => freshBob.Decode(oldAlice.Encode("{}")));
    }

    [Theory]
    [InlineData("null")]
    [InlineData("[]")]
    [InlineData("{\"type\":\"clip\"}")]
    [InlineData("{\"type\":\"secure\",\"box\":\"bad-base64!\"}")]
    [InlineData("{\"type\":\"secure\",\"box\":\"\",\"box\":\"\"}")]
    public void MalformedOrPlaintextFramesAreRejected(string json)
    {
        using var bob = Bob();
        Assert.Throws<CryptographicException>(() => bob.Decode(Encoding.UTF8.GetBytes(json)));
    }

    [Theory]
    [InlineData("1", true)]
    [InlineData("\"01\"", true)]
    [InlineData("\"2\"", true)]
    [InlineData("\"1\"", false)]
    public void SequenceMustBeExactDecimalString(string seqJson, bool reject)
    {
        using var bob = Bob();
        var sid = Fixture["clientChallenge"] + ":" + Fixture["serverChallenge"];
        var inner = Encoding.UTF8.GetBytes("{\"sid\":" + JsonSerializer.Serialize(sid) + ",\"seq\":" + seqJson + ",\"body\":\"{}\"}");
        var box = SodiumCrypto.SealAuthenticated(inner, Bytes("bobPublicKey"), Bytes("aliceSecretKey"));
        var frame = JsonSerializer.SerializeToUtf8Bytes(new { type = "secure", box = Convert.ToBase64String(box) });
        if (reject) Assert.Throws<CryptographicException>(() => bob.Decode(frame));
        else Assert.Equal("{}", bob.Decode(frame));
    }

    [Fact]
    public void OversizedFrameAndDisposedChannelAreRejected()
    {
        using var bob = Bob();
        Assert.Throws<CryptographicException>(() => bob.Decode(new byte[PeerAuthProtocol.MaxWireMessageBytes + 1]));
        using var alice = Alice();
        alice.Dispose();
        Assert.Throws<ObjectDisposedException>(() => alice.Encode("{}"));
    }

    [Fact]
    public void ChallengesHaveExactly32RandomBytes()
    {
        var first = PeerAuthProtocol.CreateChallenge();
        Assert.True(PeerAuthProtocol.IsValidChallenge(first));
        Assert.NotEqual(first, PeerAuthProtocol.CreateChallenge());
        Assert.False(PeerAuthProtocol.IsValidChallenge(Convert.ToBase64String(new byte[31])));
        Assert.False(PeerAuthProtocol.IsValidChallenge(Convert.ToBase64String(new byte[33])));
        Assert.False(PeerAuthProtocol.IsValidChallenge(null));
    }
}
