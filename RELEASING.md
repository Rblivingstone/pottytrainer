# Releasing (app signing)

Every published APK is signed with one permanent key, so a new version
installs over the old one (Android shows **Update**) and keeps the app's data.

The key lives only with you and, encrypted, in the repository's GitHub
Actions secrets. It is never committed to the repository.

## One-time setup: create the signing key

Run this on any machine with Docker (your VPS works). It asks you to choose a
password. Use a long random one and save it in your password manager.

```bash
mkdir -p ~/pottytrainer-signing
```

```bash
docker run --rm -it -v ~/pottytrainer-signing:/keys eclipse-temurin:21-jdk keytool -genkeypair -keystore /keys/pottytrainer-release.jks -storetype PKCS12 -alias pottytrainer -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Potty Trainer"
```

Make a text (base64) copy of the key file for GitHub:

```bash
base64 -w0 ~/pottytrainer-signing/pottytrainer-release.jks > ~/pottytrainer-signing/keystore.b64
```

## Add it to GitHub

In the repository on GitHub, go to **Settings → Secrets and variables →
Actions → New repository secret** and add:

| Name | Value |
| --- | --- |
| `SIGNING_KEYSTORE_BASE64` | the entire contents of `keystore.b64` (one long line) |
| `SIGNING_KEYSTORE_PASSWORD` | the password you chose |

To print the file so you can copy it:

```bash
cat ~/pottytrainer-signing/keystore.b64
```

If you use the GitHub CLI instead, run these from a checkout of the repository:

```bash
gh secret set SIGNING_KEYSTORE_BASE64 < ~/pottytrainer-signing/keystore.b64
```

```bash
gh secret set SIGNING_KEYSTORE_PASSWORD
```

## Back it up

Keep a copy of `pottytrainer-release.jks` and its password somewhere safe
and offline, for example in your password manager as an attachment. **If the
key is lost, no future version can install over the existing app.** Everyone
would have to uninstall (losing local settings) and reinstall. GitHub secrets
can't be read back, so they are not a backup.

Then delete `keystore.b64` (it's only needed for the GitHub step):

```bash
rm ~/pottytrainer-signing/keystore.b64
```

## How releases work

- Each push to `main` builds the phone and watch release APKs, signs both
  with the key, and publishes a GitHub Release. The newest ones are always at
  `https://github.com/Rblivingstone/pottytrainer/releases/latest/download/PottyTrainer.apk`
  and `.../latest/download/PottyTrainerWatch.apk`.
- The version code is the CI run number + 100, so every release counts as an upgrade.
- The release notes include the signing certificate's SHA-256 fingerprint.
  It stays the same for every release.
- If the secrets are missing, CI still builds and tests, but it skips
  publishing a release (with a warning), so an unsigned or differently signed
  APK is never published. After adding the secrets, re-run the workflow from
  the Actions tab (**Run workflow** on `main`) to publish.

## Updating phones

Send people the link above (or they can reopen it). Opening the new APK
shows **Update**. The schedule, server settings and unsent entries are kept.

The first signed release is the exception. Phones with an earlier build, which
was signed with a throwaway key, must uninstall it once before installing the
signed version. After that, updates install over the top.

## Troubleshooting

The **Set up release signing** step in the Actions run tells you what's wrong:

- *"SIGNING_KEYSTORE_BASE64 is not valid base64"* means the secret isn't the
  contents of `keystore.b64`. Spaces and line breaks from copying are fine,
  but anything else (a file path, a shell prompt, part of the text) isn't.
  Re-create `keystore.b64` and paste it again. Copying the file into the
  secret with the GitHub CLI (`gh secret set ... < keystore.b64`) avoids
  copy-paste problems entirely.
- *"Couldn't open the signing key"* means the secret decodes, but either it
  isn't the `.jks` file or `SIGNING_KEYSTORE_PASSWORD` doesn't match the
  password you chose when creating it.

After fixing a secret, re-run the workflow: in the **Actions** tab, choose
**Run workflow** on `main`.
