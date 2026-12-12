using System.Runtime.InteropServices;
using System.Security.Cryptography;

namespace Airclip.Protocol;

/// <summary>Narrow binding to the same crypto_box primitives used by Swift and Kotlin.</summary>
public static class SodiumCrypto
{
    public const int KeyBytes = 32;
    public const int NonceBytes = 24;
    public const int MacBytes = 16;
    public const int SealedBoxOverhead = 48;

    static SodiumCrypto()
    {
        if (Native.sodium_init() < 0) throw new CryptographicException("Could not initialize encryption.");
    }

    // Raw keys are only for the identity store and protocol layer; never bind or log them.
    public static (byte[] PublicKey, byte[] SecretKey) GenerateKeyPair()
    {
        byte[] publicKey = new byte[KeyBytes], secretKey = new byte[KeyBytes];
        Check(Native.crypto_box_keypair(publicKey, secretKey));
        return (publicKey, secretKey);
    }

    public static byte[] SealAuthenticated(byte[] plaintext, byte[] peerPublicKey, byte[] ownSecretKey)
    {
        ValidateKeys(peerPublicKey, ownSecretKey);
        var nonce = RandomNumberGenerator.GetBytes(NonceBytes);
        var ciphertext = new byte[checked(plaintext.Length + MacBytes)];
        Check(Native.crypto_box_easy(ciphertext, plaintext, (ulong)plaintext.Length, nonce, peerPublicKey, ownSecretKey));
        return [.. nonce, .. ciphertext];
    }

    public static byte[] OpenAuthenticated(byte[] frame, byte[] peerPublicKey, byte[] ownSecretKey)
    {
        ValidateKeys(peerPublicKey, ownSecretKey);
        if (frame.Length < NonceBytes + MacBytes) throw new CryptographicException("Invalid encrypted frame.");
        var nonce = frame[..NonceBytes];
        var ciphertext = frame[NonceBytes..];
        var plaintext = new byte[ciphertext.Length - MacBytes];
        Check(Native.crypto_box_open_easy(plaintext, ciphertext, (ulong)ciphertext.Length, nonce, peerPublicKey, ownSecretKey));
        return plaintext;
    }

    public static byte[] SealAnonymous(byte[] plaintext, byte[] peerPublicKey)
    {
        ValidateKey(peerPublicKey);
        var ciphertext = new byte[checked(plaintext.Length + SealedBoxOverhead)];
        Check(Native.crypto_box_seal(ciphertext, plaintext, (ulong)plaintext.Length, peerPublicKey));
        return ciphertext;
    }

    public static byte[] OpenAnonymous(byte[] ciphertext, byte[] ownPublicKey, byte[] ownSecretKey)
    {
        ValidateKeys(ownPublicKey, ownSecretKey);
        if (ciphertext.Length < SealedBoxOverhead) throw new CryptographicException("Invalid sealed box.");
        var plaintext = new byte[ciphertext.Length - SealedBoxOverhead];
        Check(Native.crypto_box_seal_open(plaintext, ciphertext, (ulong)ciphertext.Length, ownPublicKey, ownSecretKey));
        return plaintext;
    }

    private static void ValidateKeys(byte[] publicKey, byte[] secretKey)
    {
        ValidateKey(publicKey);
        ValidateKey(secretKey);
    }

    private static void ValidateKey(byte[] key)
    {
        if (key.Length != KeyBytes) throw new CryptographicException("Invalid key length.");
    }

    private static void Check(int result)
    {
        if (result != 0) throw new CryptographicException("Encryption or authentication failed.");
    }

    private static class Native
    {
        private const string Library = "libsodium";
        [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int sodium_init();
        [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int crypto_box_keypair([Out] byte[] pk, [Out] byte[] sk);
        [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int crypto_box_easy([Out] byte[] c, byte[] m, ulong length, byte[] nonce, byte[] pk, byte[] sk);
        [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int crypto_box_open_easy([Out] byte[] m, byte[] c, ulong length, byte[] nonce, byte[] pk, byte[] sk);
        [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int crypto_box_seal([Out] byte[] c, byte[] m, ulong length, byte[] pk);
        [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
        internal static extern int crypto_box_seal_open([Out] byte[] m, byte[] c, ulong length, byte[] pk, byte[] sk);
    }
}
