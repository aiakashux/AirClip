using System.Globalization;
using System.Security.Cryptography;
using System.Text;

namespace Airclip.Protocol;

public static class PeerAuthProtocol
{
    public const string Version = "2";
    public const int Port = 7878;
    public const string ServiceType = "_airclip._tcp";
    public const int MaxWireMessageBytes = 8 * 1024 * 1024;

    public static string CreateChallenge() => Convert.ToBase64String(RandomNumberGenerator.GetBytes(32));

    public static bool IsValidChallenge(string? value)
    {
        if (value is null) return false;
        Span<byte> bytes = stackalloc byte[32];
        return Convert.TryFromBase64String(value, bytes, out var count) && count == 32;
    }

    public static string Transcript(string role, string clientId, string serverId,
        string spaceId, string clientChallenge, string serverChallenge)
    {
        if (role is not ("client" or "server" or "finish"))
            throw new ArgumentException("Unknown authentication role.", nameof(role));
        string[] fields = ["airclip-auth-v2", role, clientId, serverId, spaceId, clientChallenge, serverChallenge];
        return string.Concat(fields.Select(field =>
            Encoding.UTF8.GetByteCount(field).ToString(CultureInfo.InvariantCulture) + ":" + field));
    }
}
