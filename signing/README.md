# Signing key (encrypted backup)

`downloader-release.jks.enc` is the downloader signing keystore, encrypted with
AES-256-CBC + PBKDF2 (200k iterations) so that a public repo never holds the
plaintext key.

Why it is here: every future APK must be signed with this same key, otherwise
Android refuses to install it over the version already on the phone. If the key
is lost, the only way forward is uninstalling the app.

## What is needed to restore it

- the file `signing/downloader-release.jks.enc` in this repo
- the passphrase, stored as the repository secret `KEYSTORE_BACKUP_PASSPHRASE`
- the keystore password and alias, stored as `KEYSTORE_PASSWORD` and `KEY_ALIAS`

The build workflow restores the key from the `KEYSTORE_BASE64` secret when it is
present, and falls back to decrypting this file with
`KEYSTORE_BACKUP_PASSPHRASE` when it is not. A fresh checkout plus the repo
secrets is therefore enough to sign the next build.

## Manual restore

```sh
openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 \
  -in signing/downloader-release.jks.enc \
  -out downloader-release.jks \
  -pass pass:"$KEYSTORE_BACKUP_PASSPHRASE"

keytool -list -v -keystore downloader-release.jks -storepass "$KEYSTORE_PASSWORD" \
  | grep SHA256
```

The certificate SHA256 must be
`13:81:E7:B0:92:B2:E6:2D:67:6F:1A:F8:12:59:81:AE:79:EC:F4:43:6D:04:0A:47:A0:5C:E1:00:BC:A4:43:1D`.

Never commit the decrypted `downloader-release.jks`.
