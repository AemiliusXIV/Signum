# Sync engine

Signum syncs through [Syncthing](https://syncthing.net), bundled inside the app so nobody has to install or set up a second program. This folder is how that engine gets into Signum, and how you can check it.

| Platform | What ships | Where it comes from |
| --- | --- | --- |
| Windows | `signum-sync.exe`, built from the official source | Syncthing's signed source tarball; only the file's labels and icon differ ("Signum sync", publisher AemiliusXIV), so Windows' network question names Signum. The copyright line credits The Syncthing Authors |
| Android | `libsyncthing.so` per CPU type | Compiled here from Syncthing's official source tarball (signature checked) with their own `build.go`, the Android NDK and the Go version Syncthing used for its official builds |

Syncthing publishes no Android build, which is why that one is compiled. The steps match how Syncthing-Fork builds its engine, including `-checklinkname=0` that the `anet` networking library needs.

## Trust

- `keys/` holds Syncthing's two public release keys. `versions.json` pins their fingerprints. Releases are currently signed with both.
- A download is only used after a valid signature from a pinned key, with no bad signatures, and a matching checksum. Go itself is checked against a SHA-256 pinned in `versions.json`, which also has to match the one go.dev publishes.
- Nothing fetched during a build is trusted on its own.

Key sources, cross-checked: [syncthing.net/release-key.txt](https://syncthing.net/release-key.txt) (2024 key) and Arch Linux's Syncthing package (2014 key).

## Build

```bash
python engine/build.py windows
python engine/build.py android
```

Needs Python 3, `gpg`, and for Android an NDK (`ANDROID_NDK_HOME`, or the SDK in `android/local.properties`). Downloads land in `engine/cache/`, results in `engine/out/`; both are ignored by git.

Updating Syncthing means changing `syncthing` (and `go`, to whatever `syncthing --version` on the new official Windows build reports, plus that Go archive's `go_sha256` entry) in `versions.json`. Then run `python engine/licences.py`.

Syncthing is licensed under the MPL-2.0; its licence ships next to the engine. A Syncthing build also contains Go and the Go modules and web page libraries Syncthing uses, each under its own licence. `python engine/licences.py` reads which ones are inside the built engines and writes all their licence texts, from Syncthing's verified source, to `licenses/Syncthing-components.txt`, which both apps ship.
