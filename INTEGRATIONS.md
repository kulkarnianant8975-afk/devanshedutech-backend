# Uploads, messaging, and local validation

## Uploads

Videos and photos accept up to 500 MiB (524,288,000 bytes). PDFs remain 100 MiB.
The UI displays these as MB. Multipart is disk-spooled at 501 MiB per file / 510 MiB
per request; nginx allows 510 MiB. The shared public Caddy proxy also needs the
Devansh-only example in deploy/Caddyfile.devansh.example. Its currently deployed
80 MB cap otherwise rejects large uploads before Java receives them. Validate the
entire shared config before reloading; preserve all other sites' blocks.

Website photographs are now written to the same durable media volume rather than
requiring Cloudinary. Existing Cloudinary links continue to work. New photograph
URLs are /api/public/images/<random-id>.<extension>. Allow JPG, PNG and WebP for
website photographs; the WhatsApp library allows JPG/PNG and MP4/3GPP. MIME and
file headers are checked. Keep the media volume mounted and include it in backups.
Progress remains visible across admin tabs. 100% transferred means saving, and
success appears only after the backend confirms storage.

Photos over 5 MiB and videos over 16 MiB are sent as public hosted links, rather
than rejected as oversized inline WhatsApp attachments. The original size is
preserved in the library. Large uploads require enough temporary and durable disk
space; they are not loaded into a byte array in Java.

## Meta WhatsApp

Edit the uncommitted backend/server .env, then recreate the backend container so
the new environment is loaded. A plain docker compose restart does not reload .env.
Preserve existing values. Do not paste secrets into chat, frontend variables, or Git.

Required for outbound sending:

- WHATSAPP_ACCESS_TOKEN: a suitable production System User token from Meta.
- WHATSAPP_PHONE_NUMBER_ID: numeric Cloud API ID, not your telephone number.
- WHATSAPP_TEMPLATE and WHATSAPP_TEMPLATE_LANGUAGE: an approved, zero-parameter
  first-contact template. hello_world is a test default; choose your approved
  production template before enabling automatic welcomes for real students.
- PUBLIC_BASE_URL: https://www.devanshedutech.com so Meta can fetch attachments.
- WHATSAPP_CHANNEL=auto (prefers Meta when configured) or meta.

For replies, also set WHATSAPP_APP_SECRET and WHATSAPP_VERIFY_TOKEN. Subscribe
Meta's messages webhook to https://www.devanshedutech.com/api/webhooks/whatsapp
using that verify token. Incoming requests must pass the app-secret HMAC check.
The existing incoming-message flow records replies and sends the course menu/packs.

WHATSAPP_WELCOME_ENABLED=true queues one approved template for each new lead
whose form includes explicit WhatsApp consent. Public enquiry and contact forms
and manual lead entry have that option. Duplicate enquiries do not queue another
welcome. Submissions do not wait for Meta; the database-backed worker sends later.
The queue survives restarts and rechecks opt-out before sending. ACCEPTED means
Meta accepted the API request, not confirmed delivery. FAILED and SENDING records
are deliberately not retried automatically: a timeout can mean the message went
through, and blindly retrying can contact the same student twice. Review those
against Meta's message history before taking another action. No historical leads
are automatically opted in or messaged.

Use Settings to see configuration presence and queue counts; Message Scripts has
the existing WhatsApp connection test. Only send a test when you intend to contact
that number. Presence does not validate token validity or delivery.

## Gemini

Set GEMINI_API_KEY in the backend environment. GEMINI_MODEL selects the model
(default gemini-2.5-flash); choose a model enabled for your key. The key is sent
in a server-side x-goog-api-key header. Connections time out after 5 seconds,
responses after 25 seconds, instead of waiting indefinitely. No key is required
for the rest of the CRM to start. Existing environment values are preserved.

## Login and security

Password login uses its response directly instead of an extra /auth/me request.
Authentication calls have a 15-second client timeout. Sessions rotate at login;
profile/password data is not logged in the browser. Per-account and per-address
rate limits protect sign-in. See security regression tests for current-account
permission refresh, deactivation, password-reset session revocation, and pinned
administrator hierarchy protections. These checks are a scoped review, not a
claim of a complete penetration test.

## Paid Demos deployment mismatch

The live frontend includes a Razorpay checkout/paid-demo board absent from the
GitHub source and deployed Java image. The production schema has no registration
or payment tables. The added compatibility endpoints return an actionable 503;
they do not claim a payment/refund occurred or fabricate an empty ledger.
The live built frontend has now been copied and verified against server hashes.
Its Paid Demos board, registration modal, and course booking buttons have been
reconstructed into editable frontend source and reconciled with the local fixes.
These are reconstructed modules, not recovered original TypeScript files.
The payment backend and provider still need implementation/configuration before
offering paid registration. The recovered UI preserves the unavailable state.
No production files, credentials, messages, payments or database records were
changed during investigation.

## Validation and remaining scope

The backend verification suite now passes 465 tests. Frontend tests cover upload
progress remaining in Saving until the server confirms, and failures after the
browser reaches 100%. Actual local HTTP validation sent full 500 MiB video and
photo bodies through Vite, verified byte-range downloads, and sent a 500 MiB
website photograph. Local password login completed in about 0.1 seconds; this is
not a measurement of production login latency. Synthetic files/accounts were
removed after validation.

Frontend dependency advisories were remediated with compatible updates, Vitest
4.1.12+, and a scoped Workbox glob override to 14.0.6+. The npm install audit
reports zero known vulnerabilities. Build/test/lint checks are rerun on that lock.
The Java framework migration and runtime dependency scan are recorded below.
Dependency scans and request-level regression tests do not constitute a full
external penetration test.

## Review covers and external players

Native uploaded video reviews use a cached JPEG at /api/public/assets/<id>/poster
when no explicit cover was chosen. The backend container installs ffmpeg; local
non-container runs need ffmpeg on PATH. Extraction reads only local uploaded
MP4/3GPP files, has a bounded timeout/concurrency, and cannot fetch external URLs.
Use the cover-photo control in the Media Library to choose a different cover,
or the photo field when editing a written/video review.

External Drive/YouTube URLs are preserved in the public review API; they are not
rewritten to a local download route. The frontend uses Drive /preview and a
YouTube embed. Drive image share pages become thumbnail URLs. Resource keys are
preserved. Share each Drive file as Anyone with the link → Viewer for public
visitors; private permissions cannot be bypassed by an embedded player. A link to
the original video remains available if embedding is unavailable. No Drive file
permissions were modified.

Review cards use a compact 4:3 cover, four columns on desktop and two on small
screens, with staggered entrance/hover transitions, reduced-motion support,
keyboard-focus restoration, and explicit playback-error handling.

Final checks for this change: 463 backend tests and 155 frontend tests passed;
frontend build and type/lint checks passed (existing lint warnings remain), and
npm audit reports zero known frontend dependency vulnerabilities. A read-only
production credential check returned Meta HTTP 401/code 190 (current token is
invalid or expired), while Gemini's model lookup returned HTTP 200. No messages,
AI generations, payment operations, credential changes or production writes were
performed. Replace the Meta token through the server environment before testing
automatic sending. The live frontend differences are now reconciled locally. The payment backend
is still unavailable; no production deployment has been performed.

## Current hosted Razorpay offer

The institute supplied https://rzp.io/rzp/ZcTb7FkI as the current all-course
registration offer. The published page resolves to pl_U92uXJuJ2ZBhgT, charges
INR 199, describes seven demo days, and collects email, phone, program, name,
and education. Public course buttons now link to this hosted page, independently
of the unavailable custom payment-order API. The older INR 999 Analytics and
Data Science pages are not used for the current buttons.

The owner confirmed the current fee is fully refundable only after all seven
days are attended. This condition is shown on the local website. Ensure the same
condition is present in the Razorpay page description/terms before publishing.
The page dropdown currently lists AI Engineering, Data Science & Machine Learning,
Data Analytics with Generative AI, AI & Machine Learning, Python, and Ai launchpad.
Course buttons describe the general offer and leave the final program selection
to that dropdown rather than claiming a missing program is eligible.

A hosted link does not prove payment and does not create a verified paid CRM
record. No success redirect or visit marks a student paid. Existing Razorpay
webhooks and a durable verified payment ledger still need connecting for automatic
CRM updates. Refunds remain manually controlled. No checkout was submitted and
no Razorpay page, payment or refund was modified during inspection.


## Java framework upgrade (11 December 2026)

The local backend now uses Spring Boot 4.2.0, upgraded from 3.2.4 through a
verified 3.5.16 intermediate build. Java 17 remains the minimum runtime. Spring
Security, Hibernate, Jackson, Tomcat and Lombok use the new Boot dependency
management; the legacy Cloudinary HTTP 4 SDK was replaced by HTTP 5 SDK 2.6.0.

The migration adapts Boot's modular web/session/test starters, Jackson 3 factory
configuration, the authentication provider constructor, standard JPA UUID IDs,
and HTTP client APIs. `spring.jackson.use-jackson2-defaults=true` preserves the
existing JSON contract. Optional CRM filters now produce an explicit unrestricted
specification when empty, as required by Spring Data 4; ownership restrictions
remain applied for restricted staff. Caching is enabled in CacheConfig rather
than duplicated on the application entry point.

Validation: Maven verify passes 465 tests, including login, session revocation,
CSRF, permissions, webhook signatures, uploads, database queries, ISO dates, null
fields and large profile-photo JSON. OSV querybatch checked all 117 resolved
compile/runtime Maven dependency versions and reported zero affected dependencies.
That is a point-in-time known-advisory check, not a guarantee against undisclosed
vulnerabilities. Development/build tools were outside that runtime scan.

The packaged 4.2.0 application also started against isolated local PostgreSQL.
HTTP checks through the frontend proxy verified login (0.20 seconds locally),
CSRF rejection, authorized review CRUD, generated UUIDs, ISO timestamps, unrestricted
CRM listing, session persistence across restart, and logout revocation. Temporary
records and authentication files were removed. PostgreSQL production data and
existing production sessions have not been exercised by this local validation.

No production deployment was performed. Before rollout, back up production data
and media, verify the upgraded build against the production configuration in a
staging environment, and retain the previous artifact for rollback. The Razorpay
CRM webhook connection and external credentials remain separate integration work.


## Production rollout (11 December 2026)

Release `20261211-boot42` is deployed to https://www.devanshedutech.com.
The runtime image was built from the Maven-verified artifact using
`deploy/Dockerfile.runtime`. A private staging container passed authenticated CRM,
CSRF, review CRUD and logout checks against a restored production database copy;
external sending was disabled and live media was mounted read-only during staging.

Production database/media/configuration/frontend backups and the previous image
were retained under `/srv/devanshedutech/backups/pre-20261211-boot42`.
`rollback.sh` in that directory restores the previous application, frontend and
proxy configuration; database/media snapshots are deliberately not restored over
newer writes automatically. Database/frontend archive checksums passed and media
backup files were compared with their originals. Only the two Devansh domain
blocks changed in the shared proxy, from 80MB to 540MB.

Live HTTPS checks passed for login, protected/public APIs, CSRF rejection, review
CRUD and logout. Full 500 MiB uploads passed for video, media-library photographs,
and website photographs; video/photo byte-range downloads returned 206. Temporary
accounts, records, files, credentials and staging database/container were removed.
The frontend response matches the verified build exactly. Frontend validation:
174 tests passed, build passed, lint/type checking passed with 56 existing warnings.

The paid-demo payment backend/webhook integration remains unavailable, and the
previously checked Meta token still needs replacement. The hosted Razorpay offer
continues to work independently. Existing reviews and library videos are currently
unpublished; this rollout did not change publication flags or publish student data.
