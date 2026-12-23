# Optional Jellyfin smoke test

Use a disposable, non-admin Jellyfin account that can read at least one song in a test music library. Use a user access token for that account. The probe uses Python 3 and makes only GET requests. It samples public server identity, the authenticated user, accessible music libraries and up to five songs. It provides a host-side API check. App sign-in and audio still need the Android acceptance tests.

In Bash, run this from the repository root:

```bash
read -rp 'Jellyfin base URL: ' CONDUCTOR_TEST_URL
read -rsp 'Jellyfin user access token: ' CONDUCTOR_TEST_TOKEN
printf '\n'
CONDUCTOR_TEST_URL="$CONDUCTOR_TEST_URL" CONDUCTOR_TEST_TOKEN="$CONDUCTOR_TEST_TOKEN" \
  python3 tools/jellyfin-smoke.py
unset CONDUCTOR_TEST_URL CONDUCTOR_TEST_TOKEN
```

For plain HTTP to a literal RFC 1918 or IPv6 ULA address, add `CONDUCTOR_TEST_ALLOW_HTTP=1` to the command's environment. Plain HTTP exposes the access token to the network. The probe disables redirects and environment proxies and keeps TLS certificate verification enabled. It reports endpoint names, HTTP status codes and counts. URLs, tokens, user details and library contents stay out of its output. It is an opt-in manual check and is excluded from CI.
