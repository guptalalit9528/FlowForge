# ADR 003 — Local identity for the single-tenant MVP

**Status** Accepted for M3.

| Criterion | Local Spring Security | External OIDC provider such as Keycloak |
| --- | --- | --- |
| Security | The application owns passwords, token rotation, revocation, abuse controls and key custody. Spring Security and Nimbus implement the cryptographic primitives. | Centralized identities and federation can move credential operations, MFA, policies and token issuance into the provider. FlowForge still owns application permissions and record checks. |
| Complexity and deployment | Java and PostgreSQL already exist. One deployable issues and verifies its own first-party tokens. | Requires client, realm, claim, identity-linking and lifecycle integration, plus deployment or managed service configuration. |
| Maintenance and cost | Lower initial infrastructure footprint. The team owns security updates, account recovery and operational hardening. | Adds provider operations or subscription cost. Shared platform controls can reduce duplication across applications. |
| Learning | Exercises secure credential verification, Spring Security, identity persistence and transaction boundaries. | Exercises OAuth/OIDC integration, federation, delegated administration and token claims mapping. |
| Enterprise fit | Suitable for the synthetic single-tenant MVP with small operator-managed cohorts. | Prefer for enterprise SSO, mandatory MFA, centralized offboarding, or a shared identity platform. |

Select local identity with BCrypt, signed short-lived access JWTs, and opaque rotated refresh credentials backed by PostgreSQL. Use Spring Resource Server validation and application role enforcement. This service issues first-party API credentials. It does not provide OAuth clients, consent or a discovery service. Keep request and task ownership independent of the identity provider. Revisit OIDC once the pilot identity requirements are known.

References: [Spring Security Resource Server](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html), [Keycloak OpenID Connect](https://www.keycloak.org/securing-apps/oidc-layers).
