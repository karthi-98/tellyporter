# Third-party sources

UxPlay and libplist are git submodules pinned to the commits below (unmodified upstream code).
OpenSSL is downloaded and built by `scripts/build-openssl.sh` into `third_party/openssl/` (git-ignored).

| Library | Source | Version | Licence | Used for |
|---|---|---|---|---|
| UxPlay | https://github.com/FDH2/UxPlay | `dcbeb07` (2026-11-28) | GPL-3.0 (`lib/` mostly LGPL-2.1, `lib/playfair` GPL-3.0) | AirPlay protocol: pairing, FairPlay, RTSP, mirror/audio streams (`lib/` only) |
| libplist | https://github.com/libimobiledevice/libplist | `c403a05` (2026-11-26), v2.8.1 | LGPL-2.1-or-later | Property lists used by the AirPlay handshake |
| llhttp | bundled in UxPlay `lib/llhttp` | as in UxPlay | MIT | HTTP/RTSP parsing |
| OpenSSL | https://github.com/openssl/openssl | 3.5.10 (LTS, supported until April 2030) | Apache-2.0 | Crypto for pairing and stream decryption (static `libcrypto`) |

OpenSSL must be 3.0 or newer: older versions carry a licence clause that is incompatible with the GPL.

Not used from UxPlay: `uxplay.cpp`, `renderers/` (GStreamer), `lib/dns_sd`, `lib/mdnsd`.
They are replaced by `app/src/main/cpp/` (JNI bridge, MediaCodec video, AAudio audio,
NsdManager-based service announcements).

## Updating

- **UxPlay / libplist:** `git -C third_party/UxPlay fetch && git -C third_party/UxPlay checkout <commit>`, then commit the
  submodule change and update this table. Check UxPlay's changelog for iOS compatibility fixes.
- **OpenSSL:** change `OPENSSL_VERSION` and `OPENSSL_SHA256` in `scripts/build-openssl.sh`
  (the checksum is published next to each release tarball), then run `bash scripts/build-openssl.sh --force`.
- Licence texts shown in the app live in `app/src/main/assets/licenses/`; refresh them if a licence changes.
