# Yuno community segments API

This Edge Function is the first backend slice for Yuno's independent community segment system. It does not call SponsorBlock.

## Actions

All write/read actions use `POST /functions/v1/yuno-community-segments` with:
- `apikey: <Supabase publishable key>`
- `Content-Type: application/json`
- `x-yuno-install-id: <random UUID generated per installation>`

The function has JWT verification disabled because it authenticates the publishable key itself. The secret key remains server-side in Supabase Edge Function secrets and is never included in the Android client.

- `{"action":"list","videoId":"abcdefghijk"}`: returns approved segments only.
- `{"action":"submit","videoId":"abcdefghijk","category":"sponsor","startMs":10000,"endMs":30000}`: creates a pending proposal. Two distinct installation identities from separate network addresses must independently confirm a near-identical segment before it becomes visible.
- `{"action":"vote","segmentId":"<uuid>","vote":1}`: one vote per installation; `-1` removes confidence and `1` supports it.
- `{"action":"report","segmentId":"<uuid>","reason":"incorrect_timing","details":""}`: one report per installation and network address. Three reports from separate network addresses hide the segment pending moderation.

## Abuse and privacy controls

- Per-install and per-IP rate limits are enforced in Postgres using an atomic function.
- Installation IDs and IP addresses are HMAC-hashed with a server-only secret. Raw IPs and raw installation IDs are not stored. Confirmation and report uniqueness also use the IP hash to prevent multiple fake installation IDs on one network from satisfying moderation thresholds. The function prefers the Cloudflare-provided client IP header over caller-supplied forwarding values.
- Public/anon/authenticated roles have no direct table or RPC privileges. All table access is through the Edge Function's server-only secret key.
- RLS is enabled on every table.
- Segment proposals are limited to valid YouTube IDs, known categories, non-negative timestamps, and a maximum 15-minute span.
- No YouTube cookies, account tokens, names, email addresses, or playback history are sent to this service.

## Current limitation

This is the backend API only. The Android editor, timeline UI, client-side sync, and moderation tooling must be added and tested in a separate Yuno PR before the feature is considered complete.
