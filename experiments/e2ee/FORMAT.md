# Bytes of the candidate

Candidate 2, suite `0xE3`. This is what the code writes and what `fixtures/` fixes. It is **no accepted format of Axonory**. A product must never accept suite codes from `0xE0`, and changing anything below means a new code. It replaces section 4 of the [proposal](../../docs/SYNC_E2EE_PROPOSAL.md) for the experiment only.

Numbers are unsigned and big-endian. `lp(x)` is the length of `x` in four bytes, then `x`. `||` joins. Text is UTF-8.

```
J(name, p1, p2, …) = lp("axonory/e2ee-experiment/2/" || name) || lp(p1) || lp(p2) || …
```

## Algorithms

One suite, no negotiation. An unknown code is refused.

| Purpose | Algorithm | Details |
| --- | --- | --- |
| All encryption | HPKE, RFC 9180, base mode, single shot | KEM `0x0020` DHKEM(X25519, HKDF-SHA256), KDF `0x0001` HKDF-SHA256, AEAD `0x0002` AES-256-GCM. Context only in `info`, associated data empty. Output `enc (32) \|\| ciphertext \|\| tag (16)` |
| All signatures | Ed25519, RFC 8032, pure | Key as 32-byte seed, public key 32, signature 64. Signatures are never compared or hashed, because CryptoKit makes a different one each time |
| Derivation | HKDF-SHA256, RFC 5869 | Salt empty, output 32 bytes unless stated |
| Digests | SHA-256 | |

There is no second AEAD and no direct call of AES-GCM. `HPKE(P, info, m)` is a message to the public key `P`.

## Envelope

| Offset | Size | Field |
| --- | --- | --- |
| 0 | 4 | `AXE1` |
| 4 | 1 | Suite `0xE3` |
| 5 | 1 | Form: 1 object of a device, 2 record of the recovery key |
| 6 | 16 | Epoch ID, random |

These 22 bytes are `header`. `vault`, `incarnation` and `id` are the aliases of `SyncBinding` and the ID of `SyncObject` as text. `place = header, vault, incarnation, id`.

```
objectSecret = HKDF(epoch secret, info J("object-secret", epoch ID))      an X25519 private key
commitment   = HKDF(epoch secret, info J("commitment", epoch ID))
plaintext    = lp(content) || zeros up to padme(4 + length of content), at least 4096
```

**Form 1**, least size 4166:

```
associated = J("body", place, "")
signed     = J("statement", associated, author, body)
content    = author (16) || Ed25519(device, signed) (64) || body
envelope   = header || HPKE(public(objectSecret), associated, plaintext)
digest     = SHA-256(signed)
```

**Form 2**, least size 4390:

```
slot(P)  = HPKE(P, J("slot", place, ""), epoch secret)                    80 bytes
slots    = slot(the one device that goes on) || slot(recovery key)
sealed   = HPKE(public(objectSecret), J("body", place, SHA-256(slots)), plaintext)     content is the body
signed   = J("recovery-record", place, SHA-256(header || slots || sealed))
envelope = header || slots || sealed || Ed25519(recovery key, signed) (64)
digest   = SHA-256(signed)
```

### Order of checks

1. At most 5 MiB, header exactly as above. **Form 2:** the signature at the end, with the public recovery key that the device knows from pairing or from paper. Without it nothing is decrypted.
2. Form 2: a slot or a known epoch key, then the content, then `commitment`. Form 1: only the key of an epoch whose record was accepted.
3. Length, size exactly `padme`, zeros.
4. Form 1: `author` at its fixed place gives the key of a member of this epoch. The signature is checked.
5. Only then the body is parsed.

Whatever fails is **strange**: it counts like an object that is not there and is shown as a warning. It never stops a device by itself. If something true was damaged, the memory of the devices, the numbers or the frontiers show the gap.

## Body

`kind (1)`, then the fields. Nothing may follow. Kinds 1 and 2 are allowed only in form 1, kinds 3 and 4 only in form 2.

| Kind | Fields |
| --- | --- |
| 1 change | Trace, note ID (16), time (8), standing (1: live, trashed, purged as 0 to 2), `lp(path)`, `lp(content)` |
| 2 admit | Trace, member |
| 3 genesis | Vault UUID (16), member, commitment (32) |
| 4 recover | Parent digest (32), count and digests of other heads (32 each), member, count and cutoffs as `seen`, count and keys (epoch ID (16), secret (32)), commitment (32) |

- Trace: `sequence (8, from 1) || digest of the own previous statement (32, zeros for the first) || count (4) || count × seen`. `seen` is `device ID (16) || sequence (8) || digest (32)`, in ascending order of the device.
- Member: `Ed25519 key (32) || lp(name)`. Device ID: first 16 bytes of `SHA-256(J("device", Ed25519 key))`.

## Recovery secret

From 256 random bits `R`: `HKDF(R, info J("recovery-" || purpose))` for `signing` (Ed25519 seed) and `agreement` (X25519 private key), and with 16 bytes of output for `vault-alias` and `incarnation-alias`. Aliases are base64url without padding.

`short(x)` is the first 80 bits of `x` in base32 (`a` to `z`, `2` to `7`) in four groups of four. The **mark** of a record is `short(digest)`. The person writes it beside `R`.

A use of the paper is one operation. The finished record is stored before the first upload, and trying again, also after a restart, sends the same bytes until the storage shows them. A new record may be made only when the begun one is shown, so that it can name it as parent or among the other heads. The same holds for genesis, for which there is no such second chance: two under one secret cannot be settled.

## Pairing

The code on the screen has two random aliases, a secret `s` (32), an expiry, and either the public recovery signing key (shown by a member) or the three request fields (shown by the new device). Its form as a QR code is not defined here.

```
session = J("pairing-session", vault alias, incarnation alias)                  aliases of the code
channel = HKDF(s, info J("pairing-secret", session))                             an X25519 private key
info    = J("pairing-" || kind, session)
message = HPKE(public(channel), info, signature (64) || content)
signed  = J("pairing-signature", info, content)
check   = short(SHA-256(J("check-code", session, recovery key, Ed25519 key, X25519 key)))
```

Every content begins with the Ed25519 key that signs it. It is parsed after the signature.

| Kind | From | Content after that key |
| --- | --- | --- |
| request | New device | `lp(name)`, X25519 key (32) |
| offer | Member | Public recovery signing key (32) |
| welcome | Member, after the confirmation | Digest of the current record (32), epoch ID (16), `HPKE(X25519 key of the new device, J("pairing-key", session, epoch ID), epoch secret)` (80), `lp(vault alias)`, `lp(incarnation alias)`, count (4) and frontier as `seen` |

The epoch key is in the welcome and not under `s` alone, so whoever has photographed the code cannot read it.

## Fixtures

`fixtures/*.axe` are one object and one record from each library. `answers.json` has every value that does not depend on randomness. Inputs are in `InteropTest.kt`, all synthetic. Any other implementation has to reproduce the answers and read the four files.
