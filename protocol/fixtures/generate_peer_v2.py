"""Generate PUBLIC TEST-ONLY libsodium vectors, independently of the C# binding.

Requires a system libsodium library. Keys are deterministic public test material.
Never use these seeds/keys/nonces in an application identity.
Regeneration changes the randomized sealed box, but not the authenticated vector.
"""
import base64
import ctypes
import ctypes.util
import json
from pathlib import Path

lib = ctypes.CDLL(ctypes.util.find_library("sodium"))
lib.sodium_init()
ptr = ctypes.c_void_p
lib.crypto_box_seed_keypair.argtypes = [ptr, ptr, ptr]
lib.crypto_box_easy.argtypes = [ptr, ptr, ctypes.c_ulonglong, ptr, ptr, ptr]
lib.crypto_box_seal.argtypes = [ptr, ptr, ctypes.c_ulonglong, ptr]


def keypair(seed):
    public, secret = ctypes.create_string_buffer(32), ctypes.create_string_buffer(32)
    assert lib.crypto_box_seed_keypair(public, secret, seed) == 0
    return public.raw, secret.raw


def b64(data):
    return base64.b64encode(data).decode("ascii")


alice_public, alice_secret = keypair(bytes(range(32)))
bob_public, bob_secret = keypair(bytes(range(32, 64)))
client_challenge, server_challenge = b64(bytes(range(32))), b64(bytes(range(32, 64)))
fields = ["airclip-auth-v2", "client", "pc:ঢাকা💻", "mac:test", "space:测试", client_challenge, ""]
transcript = "".join(f"{len(field.encode('utf-8'))}:{field}" for field in fields)
plaintext = transcript.encode("utf-8")
nonce = bytes(range(24))  # PUBLIC TEST NONCE ONLY
ciphertext = ctypes.create_string_buffer(len(plaintext) + 16)
assert lib.crypto_box_easy(ciphertext, plaintext, len(plaintext), nonce, bob_public, alice_secret) == 0
payload = '{"kindRaw":"text","text":"Hello ঢাকা 💻","imageDataBase64":null}'
payload_bytes = payload.encode("utf-8")
sealed = ctypes.create_string_buffer(len(payload_bytes) + 48)
assert lib.crypto_box_seal(sealed, payload_bytes, len(payload_bytes), bob_public) == 0
fixture = {
    "notice": "PUBLIC TEST KEYS. NEVER USE FOR REAL DEVICE IDENTITIES.",
    "alicePublicKey": b64(alice_public), "aliceSecretKey": b64(alice_secret),
    "bobPublicKey": b64(bob_public), "bobSecretKey": b64(bob_secret),
    "clientChallenge": client_challenge, "serverChallenge": server_challenge,
    "clientId": fields[2], "serverId": fields[3], "spaceId": fields[4],
    "clientTranscript": transcript,
    "authenticatedBox": b64(nonce + ciphertext.raw),
    "payload": payload, "sealedBox": b64(sealed.raw),
}
Path(__file__).with_name("peer-v2.json").write_text(json.dumps(fixture, ensure_ascii=False, indent=2) + "\n")
