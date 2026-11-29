# Vendored third-party files

Served from our own origin so the Content-Security-Policy can stay `'self'`-only and nothing is loaded from a
CDN at runtime (06-security §3.5, ADR-012). Do not edit these files; replace them to upgrade.

| File | Package | Version | License | Source |
|---|---|---|---|---|
| `stomp.umd.min.js` | [`@stomp/stompjs`](https://github.com/stomp-js/stompjs) | 7.5.0 | Apache-2.0 (`LICENSE-stompjs.txt`) | `bundles/stomp.umd.min.js` from the npm tarball |

## Verification (2026-11-29)

- npm tarball: `https://registry.npmjs.org/@stomp/stompjs/-/stompjs-7.5.0.tgz`
- npm `dist.integrity` (checked against the downloaded tarball):
  `sha512-xh3sdzEYH8M+krQGBOgj+U0BLBHd7ccTj8YM3mVxaULMTW/wx2QBWf448pilRiWZKjglhDmNILxM3W+j/Ch9uw==`
- SHA-256 of `stomp.umd.min.js`: `1cac8e0d31d3a70bf89fa7f2200243a00e02b2e8636e00fa5e760adb7d04f6fd`

## Upgrading

1. Read the release notes; download the new tarball from the npm registry.
2. Check its SHA-512 against `dist.integrity` from `https://registry.npmjs.org/@stomp/stompjs/<version>`.
3. Copy `package/bundles/stomp.umd.min.js` and `package/LICENSE`, update this table, run the manual checklist.
