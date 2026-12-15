# TEST ONLY — never used anywhere

These key pairs were generated with `ssh-keygen` solely as fixtures for the unit tests in
`app/src/test/java/io/celox/leitstand/keys/`. They are not installed on any machine, are not
authorised anywhere — except `ed25519.pub`, which is the authorised key of the throwaway test sshd
(`test-infra/sshd`, local Docker and CI) for `SshjClientIntegrationTest` — and must never be used
for real authentication.

| File | Type | Passphrase | Comment | `ssh-keygen -lf` |
|------|------|------------|---------|------------------|
| `ed25519` | Ed25519 | none | `test-ed25519` | `SHA256:5L3867BWu9Eq02Yvk8RuPlNA4EUtxNBTPnB6DkcIGlA` |
| `ed25519_encrypted` | Ed25519 | `test-passphrase` | `test-ed25519-enc` | `SHA256:97FR+w9njHdAXBUKSz2ybgQHGdXoCmw6uSjw/iC7K+s` |
| `rsa3072` | RSA 3072 | none | `test-rsa` | `SHA256:fXzJG34jIYWtpfuh44UcnEq82o73uhecva+ierKjumY` |
| `rsa1024` | RSA 1024 | none | `test-rsa1024` | `SHA256:5w2j3pByBD2/TW5XkhiIrD1A5EigfpH8wFyjaMAlYQI` (too-small case) |
| `ecdsa` | ECDSA P-256 | none | `test-ecdsa` | `SHA256:0OnQXxxIkVnz4bJcgjxfEgTcc4KSV4ge+tJmkmR7sqo` (unsupported-type case) |
