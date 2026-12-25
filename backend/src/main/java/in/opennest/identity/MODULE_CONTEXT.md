# Identity module

- Status: Telegram signup with optional linked Google OIDC by maintainer decision 25 December 2026. Spring Security, private profiles, Redis sessions/CSRF/logout, transactional accounts, and trust rules implemented; disabled until explicitly configured.
- Own users, provider identities, verified private contacts, account/profile authorization, and identity-owned listing_owner_profiles view.
- Site admins are selected by backend configuration of account UUIDs and matching current Telegram verification. The admin boundary and private profile use the same check. Authorization stays out of the session and schema. [Setup](../../../../../../../docs/AUTHENTICATION.md#site-administrators).
- Public contracts: CurrentAccount.id(), IdentityAccounts.hasVerifiedContact(UUID)/lockForListingMutation(UUID), TrustBadge.calculate. Only public common dependencies; no other module dependency. Entities/profiles/credentials remain internal.
- V1/V2 mappings UserEntity/AuthIdentityEntity remain package-private, scalar references/generated timestamps; six total ORM mappings still 76 columns. V4 contact provenance and V5 login receipts are JDBC-owned; Flyway/Hibernate validate only.
- internal.telegram creates anonymous original-session/realm/expected-contact challenges. Private Telegram self-contact checks precede six-digit HMAC-derived OTP delivery; only original-session CSRF completion signs in. No account/phone reserved at challenge creation.
- Telegram account key is issuer https://telegram.org plus validated sender ID. Never link by email/typed phone/username. Unambiguous existing verified receipt recovers its account; ambiguous/unassociated legacy accounts require explicit recovery. Preserve existing data/migrations.
- Completion advisory-locks challenge/sender then user row, atomically persists account/identity/contact/current provenance/expiring login receipt. Phone conflicts never merge accounts. Rollback keeps claim retryable; committed original-session receipts recover within challenge lifetime. Expired login receipts are ignored/deleted hourly.
- V4 current receipt retained for verified account lifetime, no history/username/vCard/plaintext OTP. Future account erasure/contact replacement must remove dependent private receipts.
- Controller rotates session ID, clears CSRF, explicitly saves minimal realm-bound principal, and privately carries retry binding across rotation. Status COMPLETED is a database receipt, not proof of browser authentication. Mutations require freshly fetched CSRF after login.
- Versioned Redis namespace invalidates old provider sessions. Cookies host-only/HttpOnly/Lax, Secure in production/HTTPS; 30-minute idle/24-hour absolute authenticated limits. Separate store/cookie/realm rejects replay; no header-based authorization.
- Telegram opt-in OPENNEST_TELEGRAM_AUTH_ENABLED, PRIMARY only. Production secret-header HTTPS webhooks; explicit development-only polling refuses registered webhook and uses Redis lease/persisted offsets. Legacy provider settings and console OTP are rejected.
- Redis Lua enforces TTL, starts/attempts/send/poll limits, chat binding and update deduplication. Codes/contacts/secrets never enter logs/browser status APIs. Fixed-host client disables redirects/paid sends and bounds body/time, honors retry_after.
- AccountStore retains typed REQUIRED/read-only profile/contact reads, preserving original failures if rollback also fails. Telegram JDBC transactions own sign-in writes; no old provider login helper remains.
- Listing publication consults verified contact and owner-row lock, then separately enforces images/quotas/versions. Login cannot bypass publication. Identity view exposes only ID/name/trust aggregates; no contact/provider fields.
- Routes/configuration/setup/current evidence: docs/AUTHENTICATION.md, docs/TELEGRAM_HANDOFF.md and docs/ai-context/API_CONTRACTS.md. No console/password fallback or automatic bot-update login.


- Current proof and manual status: docs/API_VERIFICATION.md records all listing HTTP routes exercised through Telegram-created sessions with isolated image storage; maintainer confirmed real local OTP/profile. The earlier OAuth absence check is superseded by linked Google support.

- Profile, CSRF and logout activate with Telegram. Production and development retain cookie names and use separate auth:v2 Redis namespaces.
- internal.google handles optional Google authorization code + S256 PKCE and nonce. Single-use state expires after five minutes. Fixed issuer and endpoints, backend credentials and explicit login vs link purpose. Only stable subject identifies the Google user.
- GoogleLinks locks the verified user for changes. V14 allows one active link per user and never enables historical rows automatically. Check link ID and stored Telegram provenance on Google sessions. Both login methods have equal privileges and the same 15-minute link management window.
- Phase 4 adds public InteractionAccounts. Private contact DTOs redact toString; review aggregates are assigned within the interaction-owned owner-locked transaction.

- OPENNEST_DEV_LAN_ORIGINS is an explicit DEVELOPMENT/PRIMARY CORS opt-in for at most eight exact HTTP RFC1918 IPv4 origins. Production rejects it even with authentication disabled. Existing primary origin, host-only/Lax cookies, CSRF, realm and datastore isolation stay enforced.

- Named signup: correct OTP returns anonymous NAME_REQUIRED for new identities; same-session completion with normalized fullName 1..120 creates/authenticates atomically. Existing identities retain names. Three 30s fresh resends rotate salt/HMAC without resetting attempts/expiry; generation-fenced CODE_READY retries reuse the prepared code. Plain /start resumes the bound flow or gives browser guidance.
- Unbound plain /start guidance points to the browser's copyable current-challenge /start command when Telegram reopens a chat without Start. No phone-based challenge lookup or automatic browser authentication is introduced.
