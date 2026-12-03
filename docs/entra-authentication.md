# Microsoft Entra authentication setup

The SPA uses MSAL Browser with the authorization code flow and PKCE. Spring Boot validates access tokens issued for the NexaOps API. This repository does not contain tenant IDs, client IDs, credentials, or signing keys; supply those through local environment configuration.

## Entra app registrations

Create two single-tenant registrations:

1. **NexaOps SPA**: add the local redirect URI `http://localhost:5173` under the Single-page application platform. Do not create a client secret for the SPA.
2. **NexaOps API**: expose a delegated scope such as `access_as_user`. Add app roles `MEMBER` and `ADMIN` with allowed member types set to Users/Groups. Assign users or groups explicitly. Access tokens for this API must contain the app-role claim in `roles`.
3. Under the SPA registration's API permissions, grant the delegated API scope. Use tenant-specific authority configuration; do not use `common` or `organizations` for this single-company deployment.

## Local configuration

Set the public values in `frontend/.env.local` (this file is git-ignored):

```dotenv
VITE_ENTRA_TENANT_ID=<directory-tenant-id>
VITE_ENTRA_CLIENT_ID=<spa-application-client-id>
VITE_ENTRA_API_SCOPE=api://<api-application-client-id>/access_as_user
VITE_ENTRA_REDIRECT_URI=http://localhost:5173
```

Set these on the Java backend:

```dotenv
ENTRA_ISSUER_URI=https://login.microsoftonline.com/<directory-tenant-id>/v2.0
ENTRA_API_AUDIENCE=<api-application-client-id>,api://<api-application-client-id>
NEXAOPS_CORS_ALLOWED_ORIGINS=http://localhost:5173
```

The issuer and audience must match the access token issued by the API registration. In the API registration's
manifest set `requestedAccessTokenVersion` to `2`: v2 access tokens use the issuer above and carry the API's
**client ID** as audience (v1 tokens use `https://sts.windows.net/<tenant-id>/` and the `api://` URI). Listing both
audience forms keeps validation working either way; the issuer must match the token version.

App roles are defined on the **API** registration, so they appear in the API access token, not in the SPA's ID
token. The SPA therefore shows features based on `GET /api/me`, which returns the roles the backend verified.

For the cloud demo, add the static site URL (for example `https://nexaops-web.onrender.com`) as a second
Single-page application redirect URI on the SPA registration, and set `VITE_ENTRA_REDIRECT_URI` to it. Keep the legacy admin login enabled while validating Entra sign-in and role assignment. Disable it only after the tenant's sign-in, MEMBER/ADMIN checks, and admin workflows have passed in the configured environment:

```dotenv
NEXAOPS_LEGACY_ADMIN_ENABLED=false
```

The private key for Java-to-FastAPI tokens must be a local PKCS#8 RSA key file outside the repository. Configure `AI_INTERNAL_JWT_PRIVATE_KEY_PATH`, `AI_INTERNAL_JWT_KEY_ID`, and the matching `AI_INTERNAL_JWT_PUBLIC_KEY_PATH` for FastAPI. Never put the private key or a client secret in the frontend.

## Database migration

V3 creates the local identity registry keyed by verified issuer and subject and adds nullable `documents.uploaded_by_user_id`. Existing documents remain present with a null uploader; no identity is inferred for historical uploads. Apply V3 only after a current backup and a successful restore-and-migration rehearsal. The application does not apply the live migration as part of this setup guide.

## Verification

- Sign in as users assigned `MEMBER` and `ADMIN` separately.
- Confirm a MEMBER can upload, search, and ask questions, and receives 403 for admin list/delete operations.
- Confirm an ADMIN can perform those operations.
- Confirm missing, expired, wrong-issuer, and wrong-audience tokens are rejected.
- Confirm the AI service rejects direct requests without a valid short-lived Java-signed token.
- Keep FastAPI bound to an internal interface/network path and expose only the Java API to the browser.

Until real tenant/app registration values are configured, the sign-in screen offers only the demo accounts (when enabled) and Entra sign-in cannot be exercised. Real-tenant results are recorded in `docs/release-readiness.md`.
