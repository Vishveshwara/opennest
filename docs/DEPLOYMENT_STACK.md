# OpenNest deployment stack

The maintainer confirmed on 14 December 2026 that the live Spring backend runs on an **Oracle Cloud VM**. The repository lists Supabase for PostgreSQL/PostGIS, Vercel for Next.js and `https://open-nest.space` as the public site. The 19 November Render plan is retained as a rehearsal reference. The VM service configuration and hosted behavior have not been verified from this checkout.

For production admin configuration on the VM, follow the [administrator setup](AUTHENTICATION.md#site-administrators). For a Render rehearsal, see the [Render deployment guide](DEPLOYMENT_SETUP.md). For development or acceptance tests on a workstation, follow the [Docker Desktop guide](LOCAL_DOCKER_TESTING.md).

## Where each component runs

| Component | Target | Connection and ownership |
| --- | --- | --- |
| Public website | Vercel, Next.js from `frontend/`, Node 24 | Server-rendered listing pages read the backend API. Browsers call the same API for login and owner actions. Vercel receives frontend configuration only. |
| Application API | Oracle Cloud VM, Java 25 | The repository supplies a [Linux x86-64 backend image](../backend/Dockerfile). Spring enforces authorization, signup, publication and quotas. |
| Durable data | Dedicated Supabase PostgreSQL database with PostGIS in `public` | Spring connects over hostname-verified TLS. Flyway runs at startup and Hibernate validates the result. Local integration tests use PostgreSQL 17/PostGIS 3.5. Verify the hosted versions on the selected project. |
| Sessions and Telegram challenges | Redis on Oracle Cloud | Exercise Spring Session, expiry and failure handling against the deployed store. |
| Photos | Two private Cloudflare R2 buckets | The API signs short-lived URLs. The browser uploads to staging, the backend validates and finalizes, and readers fetch signed final images. |
| Identity and maps | Telegram Bot API, optional linked Google OIDC and optional MapTiler | The hosted bot calls the backend webhook. The frontend gets an origin-restricted browser map key. Overpass enrichment stays disabled. |

The Dockerfile includes the Linux native AVIF decoder runtime and runs as a non-root user. The [repository workflows](../.github/workflows) verify code and local infrastructure. Hosting configuration, production promotion and recovery procedures still require operator setup. Keep source for the deployed revision available under AGPL-3.0-only and distribute the [third-party notices](THIRD_PARTY_NOTICES.md).

## Browser routing and isolation

Use HTTPS origins on the same site for sessions. The guide uses `https://open-nest.space` for the website and `https://api.open-nest.space` as an example API origin. These are distinct origins. Credentialed browser fetches require exact-origin CORS, an API-host-only Secure/HttpOnly/SameSite=Lax cookie and the synchronizer CSRF token on mutations. Verify the cookie flow on the deployed same-site origins. [Authentication contract](AUTHENTICATION.md)

Keep the real deployment in PRODUCTION/PRIMARY. Give preview builds independent configuration, databases, session stores, credentials and media. The main site serves listings across India regardless of hosting region.

## Decisions before public deployment

- Select service regions, plans and a monthly budget. Compare API-to-database latency, always-on compute, Key Value persistence, database backup retention, transfer, R2 operations and Vercel usage. Include domain renewal and configure billing alerts.
- Rehearse database migration and restore with the selected Supabase versions. Approve a restricted runtime role and a separately executed migration procedure. Today's backend has one datasource and rejects independent Flyway credentials.
- Verify DNS/TLS, origin and cookie handling, bot webhooks and direct R2 uploads. Protect session-creating requests at the API edge and verify alternate routes cannot bypass the limits.
- Measure JVM heap and native decoder RSS with real image sizes, search latency and database connections. Budget for up to five Hikari connections per running API instance, overlapping deploys and migration/admin connections. Test memory pressure, rejected Redis writes and alert delivery.
- Set recovery point and recovery time objectives. Restore into separate resources and rehearse a schema-compatible rollback. Keep private data out of previews, logs and release evidence. Complete moderation and retention decisions before collecting real user data.

The [Phase 6 acceptance criteria](PROJECT_PLAN.md#phase-6-task-boundaries) apply to launch. Each public release requires maintainer approval for the exact revision.
