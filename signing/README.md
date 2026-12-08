# APK signing key

`muri-apps.p12` signs the Trip Scout and Avto Dnevnik APKs built by CI, so a new build installs over the
previous one and the apps keep their data.

- PKCS#12, key alias `muri`, RSA 4096, valid until 2054. The private key is encrypted (PBKDF2 + AES-256).
- The password is **not** in the repository. CI reads it from the `SIGNING_PASSWORD` repository secret.
- Keep a copy of the password in a password manager. Without it no build can update installed apps;
  they would have to be uninstalled (data lost unless exported first).
- If the password ever leaks, create a new key and replace this file. Installed apps then need one reinstall.

This is a personal-use setup. For a Play Store app, keep the keystore itself out of the repository too.
