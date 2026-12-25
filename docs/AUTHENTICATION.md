# OpenNest authentication decisions

On 25 December 2026 the maintainer approved optional linked Google sign-in. Telegram remains the signup method. After linking, either provider authenticates the same account with identical permissions. Users can keep signing in with Google without opening Telegram again. Spring Security and backend-owned Redis sessions remain.

## Login and account identity

1. Fetch `GET /api/v1/auth/csrf` to establish an anonymous browser session and obtain its synchronizer token.
2. Submit the expected +91 contact to `POST /api/v1/auth/telegram/challenges` with that cookie and CSRF token. A five-minute challenge binds the initiating session, realm, contact, random start-token digest, and bounded attempts/rates. No account or user phone is reserved yet.
3. Open the returned botUrl and press Start. Only a fresh, unforwarded private message from a non-bot user can bind the first sender. Share the sender's own contact through the native button. Require chat.id=from.id=contact.user_id and the expected +91 number. Missing user_id fails closed.
4. The bot sends a six-digit OTP to that private chat. Enter it in the initiating browser through `POST /api/v1/auth/telegram/challenges/{id}/complete` with CSRF protection. Neither a bot event nor status polling signs anyone in.
5. Atomic completion resolves the stable Telegram sender identity, persists verified contact and receipts, rotates the session ID, clears the old CSRF token, and explicitly saves a minimal realm-bound principal. Fetch a fresh CSRF token before subsequent mutations.

The maintainer approved this contact evidence on 9 November 2026 and its use as sole authentication on 10 November. It proves access to the Telegram account associated with the shared number, not fresh SIM possession or property ownership. A six-digit code alone is never a public login bearer: the initiating private browser session and completed self-contact challenge are required. The flow does not claim resistance to active OTP phishing.

Account identity is issuer https://telegram.org plus the validated Telegram sender ID. Typed phones, display names, usernames, or email never select or merge users. After valid OTP verification, a new user receives NAME_REQUIRED while still anonymous. The original browser submits a fullName of 1..120 normalized Unicode code points with the same challenge/code to create the account and authenticate. Existing Telegram-linked or unambiguously recovered accounts sign in directly and retain their existing name. No account-existence lookup is exposed before OTP verification. Returning login must match the existing verified contact; contact replacement and identity linking are outside this flow. A phone already held by another account conflicts without disclosing that account.

## Linked Google sign-in

In **My account**, choose **Link Google account** after signing in with Telegram. Choose the Google account you want to use and return to OpenNest. Future visits can use **Continue with Google** or Telegram. Neither method changes the account ID, contact verification, profile, listings, quotas, reviews or admin eligibility. Google sign-in never calls the Telegram bot.

- `GET /api/v1/auth/google` reports `enabled`, `linked` and `canManage`. Anonymous callers receive only availability with both account flags false.
- Anonymous `POST /api/v1/auth/google/login` starts returning login. Authenticated `POST /api/v1/auth/google/link` and `POST /api/v1/auth/google/replace` start explicit linking and replacement. All require the session cookie and CSRF. Navigate the browser to the returned `url`.
- `GET /api/v1/auth/google/callback` validates the original session, purpose, five-minute single-use state, authorization code with S256 PKCE, ID token signature, Google issuer, client audience, authorized party, dates, nonce and stable subject. Only the openid scope is requested. No email matching or token persistence. The fixed frontend redirect carries an outcome. Only the authenticated profile establishes login.
- A recent sign-in within 15 minutes by either method is required to manage links. If prompted, sign out and sign in again with either available method. Replacement commits atomically. Conflicts preserve the prior link. A new link ID revokes previous Google sessions on their next request.
- CSRF-protected `POST /api/v1/auth/google/unlink` removes the active link, returning `signedOut`. It also signs out the current browser if using Google. Removing Google entirely leaves Telegram as the only login method. Use replacement instead to keep Google access.
- V14 leaves historical rows inactive. Only proving the Google subject from the same verified OpenNest account can activate an old row. Conflicts never move identities. Current stored contact provenance and the Telegram identity must still match. No live Telegram proof is required for Google access.

### Google configuration

Google is off by default. Register a separate Google web application client per environment. Use the exact backend origin from `OPENNEST_BACKEND_ORIGIN` followed by `/api/v1/auth/google/callback` as the authorized redirect URI. For example, use `http://localhost:8080/api/v1/auth/google/callback` locally with `http://localhost:3000` as the frontend. Use the configured origins consistently so the original session cookie accompanies the callback. Use verified, same-site HTTPS hosts in production. Keep callback query strings out of access logs, tracing and analytics.

Set `OPENNEST_GOOGLE_CLIENT_ID`, `OPENNEST_GOOGLE_CLIENT_SECRET` and `OPENNEST_GOOGLE_AUTH_ENABLED=true` only on the backend alongside the existing Telegram configuration. Use a private environment file locally and a secret store on hosted services. Restart the backend. The frontend reads availability from the API. Live Google and hosted configuration remain unverified.

[Google OpenID Connect](https://developers.google.com/identity/openid-connect/openid-connect) and [OAuth security best practices](https://www.rfc-editor.org/rfc/rfc9700.html) describe the provider flow and security controls.

## Preserving existing data

V1 through V4 and all existing accounts/listings remain intact. A single existing verified contact receipt for a Telegram sender can establish that user's Telegram identity during successful OTP completion. Ambiguous legacy receipts conflict; an account with only an old provider identity requires a separately reviewed recovery process. There is no email/phone auto-linking or anonymous migration endpoint.

The Redis namespace changes to opennest:<realm>:auth:v2:sessions, invalidating old provider sessions. Reverting application code must use its own session namespace and retain V14 and earlier migrations; rollback must not drop private receipts or restore obsolete authentication as an unreviewed production option.

V5 adds short-lived telegram_login_receipts for safe completion retries while the original challenge remains valid. PostgreSQL advisory locks serialize each challenge and Telegram identity, followed by the user-row lock. User, identity, verified contact, current contact receipt, and login receipt commit together. A database rollback keeps the Redis claim retryable. Committed receipts permit same-session retries after Redis challenge loss. The controller carries private retry binding across session rotation. Expired receipts are ignored immediately and deleted hourly.

## Sessions, authorization, and isolation

Sessions are opaque, HttpOnly, host-only, SameSite=Lax, Secure in production or HTTPS development. Idle expiry is 30 minutes; authenticated absolute expiry is 24 hours. Logout is CSRF-protected `POST /api/v1/auth/logout` and invalidates the session. `GET /api/v1/users/me` returns only the caller's authorized profile. Private and authentication responses are no-store.

Telegram authentication requires explicit OPENNEST_TELEGRAM_AUTH_ENABLED=true. When disabled, anonymous listing browsing remains available with exact-origin CORS while owner/account routes stay denied. Untrusted headers never select stores or grant access.

Publication still requires verified +91 contact, required validated images, ownership, and the transactional five-listing quota. Telegram signup verifies contact before creating an authenticated user, but the publication gate remains necessary for legacy and fabricated test accounts. Browsing needs no login. Google sign-in requires an existing explicit link.

Production requires secret-authenticated HTTPS webhooks. Explicit development polling uses one leased consumer and persisted offsets; it refuses an existing webhook and is forbidden in production. Console OTP, password, Basic, automatic webhook login, WhatsApp, SMS, and paid Gateway fallbacks are unavailable. Provider/dependency outages fail closed with fixed safe errors.

### Site administrators

`OPENNEST_ADMIN_ACCOUNT_IDS` is a server-only, comma-separated list of OpenNest account UUIDs. It defaults to empty. Each admin request requires an authenticated session from either provider, an allowlisted UUID, and a current verified contact receipt matching the account and its Telegram identity. The private `GET /api/v1/users/me` response exposes `isAdmin` for the account page. Admin mutations under `/api/v1/admin/**` require CSRF.

To grant access, confirm the intended person has signed in using Telegram with their verified contact on the target deployment. Obtain their OpenNest `id` from their own authenticated `GET /api/v1/users/me` response or through authorized private database access. Enter just that UUID for a sole admin. To add admins, append their verified account UUIDs separated by commas. To revoke access, remove the UUID and restart the backend with the updated setting. Existing sessions are evaluated against the new configuration on subsequent requests. Keep UUIDs in service configuration and use different values for separate environments.

For production, set `OPENNEST_ADMIN_ACCOUNT_IDS` in the Spring backend service environment on the Oracle Cloud VM. Use the account UUID from the production database. After an approved release, verify `isAdmin` in the production profile and check that a regular account lacks admin access.

From **My account → External listings**, add an individual public Housing.com flat or PG URL, write a headline and optional note, set the city/locality and rental type, and select an approximate area on the map or enter coordinates. Optionally add the quoted monthly rent, flat bedrooms (0 for a studio), Wi-Fi, gym and swimming pool. Leave unknown values blank or choose Unknown. Save the draft, then publish it from **Saved listings**. Use the same list to edit or unpublish a post. Published external posts link to the original page for photos, current prices, availability and contact. [Search behavior](LISTING_SEARCH.md#external-posts)

## Sources and verification

- [Telegram Bot API contact request and Contact fields](https://core.telegram.org/bots/api#keyboardbutton)
- [Telegram bot deep links](https://core.telegram.org/bots/features#deep-linking)
- [Spring Security session authentication and explicit context persistence](https://docs.spring.io/spring-security/reference/servlet/authentication/session-management.html)
- [Current setup, privacy limits, and verification evidence](TELEGRAM_HANDOFF.md)

Automated checks cover original-session/CSRF enforcement, rotation, old-token rejection, logout, absolute expiry, realm isolation, stable returning identity, concurrent signup/completion, legacy recovery/refusal, phone conflicts and rollback, provider retry, duplicate/untrusted contacts, bounded HTTP calls, and removed-provider route denial. Live bot identity was checked during setup. On 10 November 2026 the maintainer completed a real local self-contact/OTP login in Postman and read the authorized profile with phoneVerified=true. Hosted readiness, live repeated-login/failure/logout and R2 remain separate checks. [API_VERIFICATION.md](API_VERIFICATION.md) records cross-API coverage and OAuth removal.
