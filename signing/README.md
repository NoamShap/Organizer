# Development signing key

Development-only signing key for side-loaded test builds. It is committed on purpose
(decision by the repo owner, 2026-12-05) so every CI build has the same certificate,
which Google sign-in needs (OAuth Android client = package name + SHA-1).

SHA-1: DE:E0:14:09:4E:2B:6B:F2:45:1F:4D:CD:C3:CC:CC:B5:54:A5:66:BC

Before publishing on Google Play, use Play App Signing with a new upload key kept out of
this repository, and add Play's SHA-1 to the OAuth client.
