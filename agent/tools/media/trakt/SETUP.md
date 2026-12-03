# media/trakt — one-time setup

Connects Jarvis to Roi's Trakt account via Trakt API v2 (OAuth2 PKCE).

- **Public endpoints** (title search) work with just the app's **Client ID** (`trakt-api-key`).
- **Personal endpoints** (watchlist, custom lists, watch history, show/episode/movie watched status, personal calendar, list edits) require OAuth2.

Modern Trakt apps use **PKCE** (no `client_secret` is issued). Because Trakt access tokens expire in 24 hours and **refresh tokens rotate on every refresh**, the rotating token pair is stored in `<JARVIS_ROOT>/jarvis_data/trakt_tokens.json` (mode `0600`) rather than in `/app/secrets/.env`.

## 1. Create a Trakt API App

1. Open [trakt.tv/oauth/applications](https://trakt.tv/oauth/applications) → **New Application**.
2. Fill in a name (e.g. `Jarvis`) and set **Redirect uri** to:
   ```text
   urn:ietf:wg:oauth:2.0:oob
   ```
   *(Or any localhost redirect URI like `http://127.0.0.1:8765/callback` — you can paste the full redirected URL containing `?code=...`.)*
3. Save and copy the **Client ID**.

## 2. Add Client ID to `/app/secrets/.env`

```bash
TRAKT_CLIENT_ID=your_trakt_client_id_here
```

## 3. Authorize once via Device Code flow

Run on the host (headless-friendly — no redirect URI or local callback port needed):

```bash
JARVIS_ROOT=/app /app/jarvis_code/agent/venv/bin/python3 -m tools.media.trakt._auth
```

Open the printed `https://auth.trakt.tv/activate` URL on any device, enter the short code, and approve. The CLI polls until approved and writes `/app/jarvis_data/trakt_tokens.json` (`0600`). *(Pass `--pkce --redirect-uri ...` if you prefer PKCE Authorization Code flow.)*

## 4. Verify & re-auth

If the refresh token is ever revoked or expires without being refreshed, tools return an actionable message telling Roi to re-run step 3 — no service restart is required after re-authorizing.
