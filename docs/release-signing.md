# Release signing for cloud builds

Releases are built on GitHub (the Release workflow) or on arch (`scripts/release.sh --publish`), and all
are signed with arch's debug key (certificate SHA-256 `fe42cd9f…c97e88ed`). Every new release has to be
signed with that same key, or the phone can't install it over its copy without uninstalling, which erases
the app's data.

The Release workflow (`.github/workflows/release.yml`) signs with a key kept in the repository's
Actions secrets, so a machine without the key, like a cloud agent, can ship a release:

```bash
scripts/release.sh --publish --ci     # bump, commit, push master; GitHub builds, tags and publishes
```

The new version number reaching `master` starts the workflow, and the tag is created with the release.
Claude cloud sessions can't push tags, so don't add a tag push to this path. It also means a pull
request that changes `versionName` would release when merged, so the E2E checks fail one that changes it or
`versionCode`: leave the version to `release.sh`.

The workflow checks that the new APK's certificate matches the previous release's and refuses to
publish otherwise. On arch, `scripts/release.sh --publish` makes the same check before it commits the
version; the workflow then sees the release already exists and doesn't publish a second one.

## One-time setup on arch

Done on 2026-12-13: the four secrets hold `~/keystores/stronger-release.keystore` (the file
`keystore.properties` on arch points to; a copy of the debug key, fingerprint below). Repeat these
steps only if the key changes.

Run these in the stronger folder on arch, signed in with `gh`. They read the key straight from disk
into GitHub, so it never appears in a terminal, a file or a chat.

1. Check the key is the one the phone's copy is signed with. The SHA256 line must read
   `FE:42:CD:9F:E4:94:23:E3:AB:0F:65:10:25:9D:3D:45:3F:41:E0:16:0F:E7:6B:2E:50:0B:9C:89:C9:7E:88:ED`:

   ```bash
   keytool -list -v -keystore ~/keystores/stronger-release.keystore -storepass android -alias androiddebugkey | grep SHA256
   ```

2. Add the four secrets:

   ```bash
   base64 -w0 ~/keystores/stronger-release.keystore | gh secret set STRONGER_KEYSTORE_BASE64
   gh secret set STRONGER_STORE_PASSWORD --body android
   gh secret set STRONGER_KEY_ALIAS --body androiddebugkey
   gh secret set STRONGER_KEY_PASSWORD --body android
   gh secret list    # shows the four names, never the values
   ```

   If arch ever moves to a real release key in `keystore.properties`, set the secrets from that
   file's keystore, alias and passwords instead. The certificate check above still applies.

## Who can use the key

Secrets are not given to pull requests from forks, and the workflow only runs when `master` or a
`v*` tag is pushed, which needs write access to the repository. Anyone with write access could still change a
workflow to read the secrets, so keep write access to people you trust.

To stop cloud builds, delete the secrets: `gh secret delete STRONGER_KEYSTORE_BASE64` (and the
other three).
