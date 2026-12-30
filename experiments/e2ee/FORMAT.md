# Bytes of the experiment

This is what `Wire.kt`, `Envelope.kt`, `Bodies.kt`, `Recovery.kt` and `Pairing.kt` write. It follows section 4 of the [proposal](../../docs/SYNC_E2EE_PROPOSAL.md) with the changes listed at the end. It is no format of Axonory, and suite codes from `0xE0` must never be accepted by a product.

Numbers are unsigned and big-endian. `lp(x)` is the length of `x` in four bytes, then `x`. `||` joins. Text is UTF-8.

```
J(name, p1, p2, …) = lp("axonory/e2ee-experiment/1/" || name) || lp(p1) || lp(p2) || …
```

## Envelope

| Offset | Size | Field |
| --- | --- | --- |
| 0 | 4 | `AXE1` |
| 4 | 1 | Suite: `0xE1` or `0xE2` |
| 5 | 1 | Form: 1 object, 2 control record |
| 6 | 16 | Epoch ID, random |
| 22 | 0 or 1280 | Form 2 only: 16 slots of 80 bytes |
| 22 or 1302 | rest | Sealed body |

`header` is the first 22 bytes. `vault`, `incarnation` and `id` are the aliases of `SyncBinding` and the ID of `SyncObject` as text.

```
slotContext = J("slot", header, vault, incarnation, id, "")
associated  = J("body", header, vault, incarnation, id, form 2 ? SHA-256(all slots) : "")
```

**HPKE** is always RFC 9180 base mode, single shot, KEM `0x0020`, KDF `0x0001`, AEAD `0x0002`, with empty associated data. The output is `enc (32) || ciphertext || tag (16)`.

- **Slot:** HPKE to a device or to the recovery key, `info = slotContext`, plaintext is the epoch secret (32). Unused slots are sealed to key pairs that are thrown away. All 16 are shuffled.
- **Sealed body, suite `0xE1`:** `secret = HKDF-SHA256(epoch secret, salt "", info J("object-secret", epoch ID), 32)` is an X25519 private key. The body is one HPKE message to its public key with `info = associated`.
- **Sealed body, suite `0xE2`:** `salt (32) || nonce (12) || ciphertext || tag (16)`. AES-256-GCM with `associated` as associated data and the key `HKDF-SHA256(epoch secret, salt, info J("message-key", epoch ID), 32)`. Salt and nonce are random.

## Plaintext

| Offset | Size | Field |
| --- | --- | --- |
| 0 | 4 | Length `n` of the body |
| 4 | 16 | Author: device ID, or zeros for the recovery key |
| 20 | 32 | Statement digest of the control record it was written under, zeros for genesis |
| 52 | `n` | Body |
| 52 + n | 64 | Ed25519 signature |
| 116 + n | rest | Zeros up to `padme(116 + n)`, at least 4096 |

```
signed           = J("signature", associated, author, control, body)
statement digest = SHA-256(signed)
device ID        = first 16 bytes of SHA-256(J("device", Ed25519 public key))
commitment       = HKDF-SHA256(epoch secret, salt "", info J("commitment", epoch ID), 32)
```

Refused: another magic, suite or form, more than 5 MiB, a size that is not the padded one, nonzero padding.

## Body

`kind (1) || sequence (8) || previous statement digest (32) || count (4) || count × seen`, then the fields of the kind. A `seen` is `device ID (16) || sequence (8) || statement digest (32)`, in ascending order of the device. Genesis and recover have zeros there. Nothing may follow the last field.

| Kind | Fields |
| --- | --- |
| 1 change | Note ID (16), time (8), standing (1: live, trashed, purged as 0 to 2), `lp(path)`, `lp(content)` |
| 2 genesis | Vault UUID (16), recovery Ed25519 key (32), recovery X25519 key (32), member, commitment (32) |
| 3 admit | Member |
| 4 revoke | Cutoff as `seen`, start |
| 5 rotate | Start |
| 6 recover | Member, count and cutoffs as `seen`, count and keys (epoch ID (16), secret (32)), commitment (32) |

A member is `Ed25519 key (32) || X25519 key (32) || lp(name)`. A start is `previous epoch ID (16) || previous epoch secret (32) || commitment (32)`. The commitment is that of the epoch whose key opens this record.

## Recovery secret

From 256 random bits `R`: `HKDF-SHA256(R, salt "", info J("recovery-" || purpose), size)` for `signing` (32, Ed25519 seed), `agreement` (32, X25519 private key), `vault-alias` (16) and `incarnation-alias` (16). Aliases are written in base64url without padding.

## Pairing

The code on the screen has two random aliases, a secret `s` (32), an expiry and either the statement digest of genesis (shown by a member) or the member record (shown by the new device). Its transfer into a QR code is not defined here.

```
session = J("pairing-session", vault alias, incarnation alias)          aliases of the code
channel = HKDF-SHA256(s, salt "", info J("pairing-secret", session), 32)  an X25519 private key
message = HPKE to channel, info J("pairing-" || kind, session), plaintext lp(content) || signature (64)
signed  = J("pairing-signature", J("pairing-" || kind, session), content)
check   = first 80 bits of SHA-256(J("check-code", session, genesis digest, Ed25519 key, X25519 key)) in base32
```

| Kind | From | Content |
| --- | --- | --- |
| request | New device | Member |
| offer | Member | Genesis digest (32), Ed25519 key of the sender (32) |
| welcome | Member, after the confirmation | Genesis digest (32), control head (32), `lp(vault alias)`, `lp(incarnation alias)`, Ed25519 key of the sender (32), count (4) and frontier as `seen` |

## Differences from the proposal

| Proposal | Here | Why |
| --- | --- | --- |
| XAES-256-GCM | Suites `0xE1` and `0xE2` | Neither CryptoKit nor Swift Crypto offers it |
| Digests over the envelope | Digests over the signed content | A member can encrypt a foreign statement again, see the [report](REPORT.md) |
| The writer is named in the body, the body is parsed after the signature | Author and control record have fixed places before the body | Without the author there is no key to check the signature with |
| Epoch secret used as the object key | Derived keys for each use | One key for one algorithm |
| Real aliases in the first messages | Only in the welcome | An unconfirmed device does not learn them |

`fixtures/*.axe` hold one object and one control record for each library and suite, with the synthetic keys in `InteropTest.kt`.
