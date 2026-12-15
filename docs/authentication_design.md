# Authentication and session lifecycle

FlowForge uses first-party local accounts, BCrypt at cost 12 and HS256 access JWTs using Spring Security and Nimbus. Supply a random Base64-encoded key of at least 32 bytes through the deployment secret store. Set distinct keys, issuers and audiences for separate environments. The issuer and audience are validated along with signature, expiration, issued time, session ID and user identity.

```mermaid
sequenceDiagram
    participant C as API client
    participant A as Authentication service
    participant P as PostgreSQL
    C->>A: POST login with email and password
    A->>P: Lock account and read stored hash
    A->>A: Verify BCrypt and account status
    A->>P: Insert session, refresh hash and audit event
    A-->>C: Access JWT and opaque refresh token
    C->>A: GET me with Authorization Bearer
    A->>A: Validate JWT
    A->>P: Check live session, enabled user and roles
    A-->>C: Public user fields
    C->>A: POST refresh with opaque credential
    A->>P: Lock user, check session, consume token and insert replacement
    A-->>C: New access and refresh tokens
    C->>A: POST logout with Authorization Bearer
    A->>P: Revoke session and audit logout
    A-->>C: 204
```

Access defaults to 15 minutes. Each login creates a seven-day absolute refresh session by default. Rotation preserves that expiration and returns a new random credential. The database stores SHA-256 digests of random 256-bit refresh credentials. Consumed rows allow reuse detection. A replay within an active session revokes the entire session and returns a generic 401. Serialize refresh calls in the client, since simultaneous reuse or retries after a lost refresh response can force a fresh login.

Each protected request validates the JWT and reads the session, account status and current role assignments from PostgreSQL. Logout revokes the current session. Password changes, role changes, and deactivation revoke all sessions for the affected user. A request already in progress may complete. Future approval transactions must recheck access while locking their mutable request/task state.

## Transport and hardening

Use HTTPS in deployed environments. Scripts continue to send explicit JSON credentials to login and refresh. The browser uses the same authentication service through separate cookie endpoints. Access JWTs live in memory. The HttpOnly ff_refresh cookie is restricted to /api/v1/auth/browser with SameSite Strict. Secure is mandatory outside local and demo profiles. Cookie operations require X-FlowForge-Browser with value 1. Fetch metadata, when present, must indicate same-origin. Cross-origin preflight does not allow that header. Business endpoints require bearer authentication even when cookies are present.

Browser startup rotates an existing cookie before protected routes mount. A shared promise coordinates each tab, and Web Locks serialize cookie requests across supporting browsers. A random nonsecret storage event invalidates other tabs on account switches. Remember me sets a persistent cookie with a fixed 30-day server deadline by default. Ordinary cookies last for the browser session with a seven-day server maximum.

## Local registration

Run in PowerShell from the project root with Docker Desktop running. On a fresh machine, copy backend/.env.example to a private environment file outside the checkout. Supply independent random database passwords, a Base64 signing key of at least 32 random bytes, a demo passphrase and, for full provisioning, the example.invalid bootstrap operator email and a separate passphrase. Use a distinct database volume for this project.

```powershell
$envFile = "$env:LOCALAPPDATA\FlowForge\demo.env"
docker compose --env-file $envFile -p flowforge-demo1412 -f compose.production.yaml -f compose.demo.yaml up -d --build --wait
docker compose --env-file $envFile -p flowforge-demo1412 -f compose.production.yaml -f compose.demo.yaml ps
```

Open http://127.0.0.1:8080/register and use a unique address under example.invalid. Choose a Department ID and a passphrase of at least 12 characters within 72 UTF-8 bytes. Check http://127.0.0.1:8025 and confirm the link. If DEMO_APPROVAL_REQUIRED=true or DEMO_AUTO_MEMBERSHIP=false, an identity administrator opens Users, filters PENDING and approves the account. Approval policy is captured at registration. DEMO_REGISTRATION_ENABLED=false closes intake. Reuse the project name and environment file across restarts. Anyone with access to the local Mailpit UI can read all demo links. Keep it private and use synthetic accounts only.

## Registration and recovery

The server rejects unexpected fields, normalizes email, checks the optional exact-domain allowlist and assigns only REQUESTER. A database unique key serializes duplicate addresses. Existing addresses get the same outcome without overwriting the user or sending another message. Use resend for pending verification. Registration requires a department UUID from the public directory. The requested department stays separate until approval. See [membership policy](departments.md).

Registration begins in VERIFY when confirmation is required. Verification moves it to PENDING if approval is required, otherwise APPROVED. Only enabled approved accounts can authenticate. An identity administrator may reject a waiting registration or deactivate an approved account. Self-service updates accept names only. Email editing is unavailable.

Forgot password returns the same response for syntactically valid addresses when mail is configured. Active users receive a reset link. Verification and reset use independent random 256-bit credentials in URL fragments. A confirmation form prevents simple mail scanners from consuming a link. The browser removes the fragment. The server stores a SHA-256 digest, checks database time and consumes the link under a user lock. Resend replaces the old link. Reset revokes all sessions and requires a fresh login. Cleanup runs hourly. Verification defaults to 24 hours, reset to 20 minutes.

## Production mail

Use compose.production.yaml alone for closed registration without outbound mail. For external SMTP add -f compose.smtp.yaml and limit outbound traffic to the approved relay at the host firewall. Set FLOWFORGE_PUBLIC_URL to the HTTPS origin without a trailing slash. Configure FLOWFORGE_SMTP_HOST, FLOWFORGE_SMTP_PORT, FLOWFORGE_MAIL_FROM and protected FLOWFORGE_SMTP_USER and FLOWFORGE_SMTP_PASSWORD as needed. SMTP requires STARTTLS and hostname validation. Synthetic example.invalid recipients are suppressed outside capture. Email recovery requires SMTP. Registration requiring verification fails startup without mail settings.

FLOWFORGE_REGISTRATION_ENABLED defaults to false. FLOWFORGE_APPROVAL_REQUIRED and FLOWFORGE_VERIFY_EMAIL default to true. FLOWFORGE_EMAIL_DOMAINS accepts comma-separated exact domains. FLOWFORGE_VERIFICATION_TTL, FLOWFORGE_RESET_TTL and FLOWFORGE_REMEMBER_TTL take ISO durations. Keep registration closed pending owner approval. Do not load compose.demo.yaml in production. Delivery runs in an in-process queue after commit. Delivery failures or restarts may require a new link. Confirm external mailbox delivery and ingress controls before deployment.

CORS defaults to an empty cross-origin allowlist. Configure exact HTTP(S) origins with `FLOWFORGE_CORS_ALLOWED_ORIGINS`; credentials are disabled for CORS. Spring Security writes its default security headers. Successful credential responses specify no-store. Login uses a bounded one-minute per-source and aggregate throttle in this process. It uses the immediate network peer, so a reverse proxy can share a bucket; add ingress throttling and trusted proxy configuration for real pilots. Normal invalid logins are recorded without addresses, passwords, email values or token material. Over-limit requests are rejected before BCrypt or DB work.

## Operations

Set `FLOWFORGE_JWT_SIGNING_KEY`, `FLOWFORGE_JWT_ISSUER`, `FLOWFORGE_JWT_AUDIENCE`, `FLOWFORGE_ACCESS_TTL` and `FLOWFORGE_REFRESH_TTL` as needed. The signing key is required. Rotate the signing key through deployment and revoke affected sessions if compromise is suspected. This release uses a single active key and has no automated key rotation. Retain consumed token hashes while their session can be refreshed. An operator must schedule expired-session cleanup and define audit retention before deployment.

Bootstrap the first `IDENTITY_ADMIN` through operator-supplied environment secrets. REST callers cannot grant or alter that operator role. Logout does not accept tokens in query strings. User administration, MFA, password recovery, federation and shared rate limiting have distinct lifecycle and production requirements. Local password changes require the current password. See [security design](security_design.md), [permissions](role_permission_matrix.md), and [API examples](api_design.md).

## RC1 synthetic provisioning

The [local-only script](../backend/scripts/setup-demo-organization.ps1) checks the loopback demo capture policy before reading its local secret file. It uses the standard authenticated identity API, creates no administrator, leaves existing accounts intact and logs out. Keep the secret file and Mailpit accessible only to the demo operator. Use separate participant identities and private credentials for supervised work.
