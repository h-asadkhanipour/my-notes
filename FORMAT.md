# Vault file format, version 1

This file is the specification. Any language must be able to read a vault from this description alone. All integers are little-endian. All text is UTF-8.

## Files

A vault is a folder. Each device writes only its own file in it:

    vault-<device>.log

`<device>` is 1 to 32 characters of `a-z`, `A-Z`, `0-9`, `-` or `_`. Every device uses a different name. The folder is copied between devices by a file-sync tool such as Syncthing. Because no file is written from two places, the sync tool never creates conflict copies.

All files in one vault have byte-identical headers (same salt, same parameters, same key check).

A file is append-only: the header, then records. A reader merges all `vault-*.log` files in memory.

## Header (94 bytes)

| offset | size | field |
|-------:|-----:|-------|
| 0 | 8 | magic: `SNVAULT` followed by a zero byte |
| 8 | 2 | format version (u16), currently 1 |
| 10 | 4 | Argon2id memory cost in KiB (u32) |
| 14 | 4 | Argon2id iterations (u32) |
| 18 | 4 | Argon2id parallelism (u32) |
| 22 | 16 | random salt |
| 38 | 56 | key check |

Key derivation: Argon2id, version 0x13, output 32 bytes, password = the passphrase as raw UTF-8 bytes (no truncation, no normalisation), salt = bytes 22..38.

Key check: `nonce (24 bytes)` followed by the XChaCha20-Poly1305 encryption (plaintext + 16-byte tag, 32 bytes) of the 16 ASCII bytes `SNVAULT-KEYCHECK`. The associated data is header bytes 0..38. If it does not decrypt, the passphrase is wrong.

Readers must reject parameters above 4 GiB memory, 64 iterations or 16 lanes, so a hostile file cannot exhaust memory.

## Records

After the header, zero or more frames:

| size | field |
|-----:|-------|
| 4 | frame length N (u32), 40 <= N <= 16 MiB |
| 24 | random nonce |
| N - 24 | ciphertext followed by the 16-byte Poly1305 tag |

Cipher: XChaCha20-Poly1305 with the derived key. The associated data is the complete 94-byte header, so a record cannot be moved into another vault.

### Plaintext of a record

| size | field |
|-----:|-------|
| 16 | rec_id: random id of this version |
| 16 | note_id: random id of the note this version belongs to |
| 1 | number of parents P (0 to 255) |
| 16 x P | parent rec_ids |
| 8 | counter (u64): 1 for a new note, otherwise max(parent counters) + 1 |
| 1 | deleted flag: 0 or 1 |
| 4 + n | category: u32 length, then UTF-8 |
| 4 + n | title: u32 length, then UTF-8 |
| 4 + n | body: u32 length, then UTF-8 |

Nothing may follow the body. Any other value for the deleted flag, bad UTF-8, or leftover bytes makes the record invalid.

## Merge rules

1. Collect the records of every file. Records with the same rec_id are the same version.
2. Group by note_id.
3. A parent link counts only if the parent exists in the group and its counter is lower than the child's counter. This ignores cycles and links to records that have not arrived yet.
4. The heads of a note are the records that no other record in the group names as a counted parent.
5. One head: that is the current version of the note. If its deleted flag is set, the note is deleted.
6. More than one head: the note is in conflict. Show all heads and let the user choose.
7. Resolving a conflict writes a new record whose parents are all current heads, whose counter follows rule above, and whose content is the chosen version (including its deleted flag).

Edits and deletes are new records with the previous head as their only parent. A delete has the deleted flag set and empty text fields. Clocks are never used. Merging is a set union, so it does not depend on file order.

## Reading damaged files

- Header too short, wrong magic, or different from the other files: the file is ignored and reported. Unknown format version: reject.
- A record that fails authentication or has an invalid plaintext: skip it, report it, continue with the next frame.
- A frame length outside the allowed range: stop reading that file, report it.
- A final frame that is cut off: stop reading that file, report it. A writer repairs its own file by cutting the incomplete frame off before appending.

## What is visible without the passphrase

Format version, Argon2id parameters, salt, the number of records and their sizes, the file sizes, and the device names in the file names. Category, title, body, ids, counters and the deleted flag are encrypted.

## Compatibility rule

A new version of the software must open every vault written by an older format version, and must never delete or rewrite old data without keeping it readable. Changing `FORMAT_VERSION` requires a reader for the old version, and a test that opens a committed vault of that old version.

## Not covered by version 1

Attachments and images, compaction of a device file, and removal of a whole trailing record by an attacker (the file stays valid, only shorter).
