# Encrypted sync object format, version 1

**Proposed, not reviewed.** This page writes down what the Stage 2 code does, so that an independent cryptographer can read it next to [ADR 0009](adr/0009-simplified-sync-encryption.md) and [ADR 0010](adr/0010-mvp-sync-cryptographic-scheme.md). Both stay Proposed. Until the review approves them and this format, only synthetic data on test accounts may be encrypted, and no public release may enable it.

The code is in [`:core:crypto`](../core/crypto/src/commonMain/kotlin/com/ifyou/axonory/crypto): `SyncFormat.kt` has the constants and the strict parser, `SyncCipher.kt` the construction, `RecoveryKey.kt` the recovery key, `WrappedKeys.kt` the selection rule. Platforms give it four operations (`SyncPrimitives`): random bytes, HKDF-SHA256, AES-256-GCM seal and open. Tink implements them on Android and the JVM (`subtle.Hkdf` and an `AesGcmKey` with a 12-byte IV, a 16-byte tag and `NO_PREFIX`), CryptoKit on macOS.

## Layout

Numbers are big-endian. `lp(x)` is a 4-byte length and then `x`. An identifier is UTF-8 of 1 to 128 bytes.

```
"AXS1" || u16(version = 1) || u8(kind) || lp(vault) || lp(incarnation) || lp(object_id) || fields of the kind || body
```

| Kind | Code | Fields | Body |
| --- | --- | --- | --- |
| envelope | 1 | `lp(publication_id) \|\| u16(parent_count) \|\| lp(parent)…`, at most 256 parents | `salt (32) \|\| nonce (12) \|\| ciphertext \|\| tag (16)` |
| blob | 2 | `lp(blob_id)` | the same |
| wrapped-key | 4 | `u32(generation) \|\| lp(kdf_id) \|\| wrap_salt (32)`, generation from 1, `kdf_id = "hkdf-sha256"` | `nonce (12) \|\| encrypted vault key (32) \|\| tag (16)` |

Codes 3 (snapshot) and 5 (snapshot-chunk) are reserved for Stage 3, and this reader refuses them. A whole object has at most 5 MiB, header included. The parser checks every bound before any key is used and accepts no bytes that do not fit. The header is readable without a key. It is a hint until the object opens.

## Keys

- **Vault key:** 32 random bytes of one incarnation. It is input of HKDF and never an AES key.
- **Recovery key:** 16 random bytes, shown as 26 Crockford Base32 symbols and a mod-37 check symbol, exactly as in ADR 0010. There is no password and no second slot.
- **Key of an object:** HKDF-SHA256 of the vault key with the 32-byte salt of the object and `info = lp("axonory-sync/v1/object") || lp(kind byte) || u16(version) || lp(vault) || lp(incarnation) || lp(object_id) || fields of the kind`.
- **Key of a wrap:** HKDF-SHA256 of the recovery key with the salt of the wrap and `info = lp("axonory-sync/v1/wrap") || lp(kdf_id) || u16(version) || lp(vault) || lp(incarnation) || u32(generation) || lp(object_id)`.

Every seal draws a new salt, so one AES key seals one message. A retry sends the bytes that were saved before the first upload. It never seals again.

## Associated data

`lp("axonory-sync/v1/aad")`, then `lp` of every header field in the order above, numbers, magic and the salt of a wrap included. A change of any of them makes the object fail to open. The reader also compares the vault, the incarnation and the object ID with the name under which Drive gave it the object.

## Which wrap counts

The rule of ADR 0009: only the highest generation counts. If the recovery key opens no wrap of it, the store stays closed, even if an older generation would open. If its wraps give different vault keys, nothing is written. A wrap of an unknown version or kind is ignored. A damaged wrap closes the store.

A device that already holds the vault key remembers the bytes of every wrap it came from, not only their names. Other bytes under a known name close the store for it, and a wrap that leads to another vault key never replaces the key it holds. It can still replace all keys, because the notes open with its key.

## Test vectors

[`scripts/sync-vectors.mjs`](../scripts/sync-vectors.mjs) is a second implementation on Node and OpenSSL. It shares no code with the apps and writes [`SyncVectors.kt`](../core/contract/src/commonMain/kotlin/com/ifyou/axonory/contract/SyncVectors.kt). `node scripts/sync-vectors.mjs --check` compares them. It is run by hand, because nothing else in this repository needs Node.

`SyncCryptoContract` runs the vectors on both platforms, together with RFC 5869 cases, the recovery keys of ADR 0010, another key, each changed header field, damage in each part, truncation, and sizes up to the limit and one byte over it. `scripts/sync-exchange.sh` makes new objects on each run: Tink creates a store, CryptoKit opens it with the recovery key and answers, and Tink opens the answer.

## Questions for the reviewer

These are choices of the implementation or open points of the ADR. None is approved.

1. Is one HKDF subkey per object with a random nonce acceptable for several offline writers, and is the soft cap of 2^20 objects in one incarnation needed? The code does not enforce the cap.
2. ADR 0010 does not name a label for the associated data. The code uses `axonory-sync/v1/aad` and puts a length before every field. In the HKDF `info` the numbers of a kind have no length, as the ADR writes it. Should both encodings be the same?
3. The salt of an object is not in the associated data, because it already decides the subkey. The salt of a wrap is. Should both be?
4. `lp(kind)` is read as the length of one byte and the code of the kind.
5. Generations start at 1. There is no bound on a jump between generations, and no `WRAPPED_KEY_GENERATION_JUMP` is reported. Anyone who can write to `appDataFolder` can therefore close the store with a wrap of a huge generation. Replacing all keys from a device that still holds the vault key repairs it.
6. Incarnations are found by the names of files, which nothing authenticates. Whoever can write to the folder can add a second store. The apps then stop and say so.
7. `subtle.Hkdf` is a public Tink class outside its high-level API. Is it an acceptable entry point?
8. Is Crockford's check symbol with its five extra characters right for a key that people write by hand?
9. Are the hardware rule and the locked-device rule for the Android cache sufficient?
