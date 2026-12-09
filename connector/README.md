# CMF Companion · Claude connector

Your own private [remote MCP server](https://modelcontextprotocol.io) that lets Claude read your
CMF Watch data. It runs free on Cloudflare Workers. Claude signs in with **your Google account**,
and only the emails in `ALLOWED_EMAILS` get in. The phone app uploads daily aggregates (totals,
hourly averages, sleep sessions) after each sync. Raw samples and GPS never leave the phone.

Tools Claude gets (all read-only): `data_status`, `get_overview`, `get_day`, `get_sleep`, `get_workouts`, `get_trend`.

## One-time setup (about 15 minutes)

You need a free Cloudflare account and a Google account. Run these commands on a computer, in this folder.

1. **Install and log in**
   ```bash
   npm install
   npx wrangler login
   ```
2. **Create the storage**
   ```bash
   npx wrangler kv namespace create OAUTH_KV
   ```
   Put the printed `id` into `wrangler.jsonc` in place of `<Add-KV-ID>`.
3. **Deploy once to learn your address**
   ```bash
   npx wrangler deploy
   ```
   It prints `https://cmf-claude-connector.<your-subdomain>.workers.dev`. Set `MCP_RESOURCE` in
   `wrangler.jsonc` to that address plus `/mcp`.
4. **Create a Google sign-in client.** In the [Google Cloud console](https://console.cloud.google.com/apis/credentials):
   - Configure the OAuth consent screen: External, add your own Gmail as a test user.
   - Create credentials → OAuth client ID → Web application.
   - Authorised redirect URI: `https://cmf-claude-connector.<your-subdomain>.workers.dev/callback`
5. **Add the secrets**
   ```bash
   npx wrangler secret put GOOGLE_CLIENT_ID
   npx wrangler secret put GOOGLE_CLIENT_SECRET
   npx wrangler secret put ALLOWED_EMAILS        # your Gmail, e.g. you@gmail.com
   openssl rand -hex 32 | npx wrangler secret put COOKIE_ENCRYPTION_KEY
   npx wrangler deploy
   ```
6. **Link the phone.** In the app, go to Watch → Claude, enter the address and tap *Sign in with Google*.
   After sign-in, tap *Open CMF Companion*. Then tap *Upload now*.
7. **Add it to Claude.** On claude.ai, go to Settings → Connectors → *Add custom connector*.
   Paste `https://cmf-claude-connector.<your-subdomain>.workers.dev/mcp`, then press Connect and sign in with Google.
   Once added, it also works in the Claude mobile apps.

## Security notes

- Claude gets an OAuth token from this server (OAuth 2.1 + PKCE, dynamic client registration via
  `@cloudflare/workers-oauth-provider`). Google sign-in proves who you are, and anyone not in `ALLOWED_EMAILS` is refused.
- The phone's upload token is random (256-bit). The server stores only its SHA-256 hash, and the phone
  keeps it encrypted with the Android Keystore. Uploads need that token. Reading needs the Claude OAuth token.
- To revoke all phone tokens, delete the `health:token:*` keys in the KV namespace from the Cloudflare dashboard.
- This is a wellness tool, not a medical device.

## Local test

```bash
cp .dev.vars.example .dev.vars   # fill in values; use http://localhost:8788/callback as a Google redirect URI
npm run dev
npm run type-check
```
