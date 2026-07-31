# Temporary Vercel and Cloudflare Tunnel Deployment

Last reviewed: 2026-07-31

## Intended topology

```text
https://cort-ai.in and https://<tenant>.cort-ai.in
    -> Vercel frontend

https://api.cort-ai.in
    -> Cloudflare named tunnel
    -> http://localhost:8080
```

This is a temporary testing topology. The laptop running `cloudflared`, the
Spring Boot process, and Docker must remain online.

## Environment-only application configuration

The backend requires one standard-layout domain variable:

```env
ROOT_DOMAIN=cort-ai.in
```

It derives all of the following without source changes:

- tenant roots: `cort-ai.in,localhost`;
- invitation and onboarding URLs: `https://{subdomain}.cort-ai.in`;
- credentialed REST and WebSocket CORS origins: `https://cort-ai.in` and
  `https://*.cort-ai.in`, plus the local development origins;
- public backend URL: `https://api.cort-ai.in`.

The Vercel project requires one Production build variable:

```env
VITE_ROOT_DOMAIN=cort-ai.in
```

The frontend derives the HTTP API URL, WebSocket URL, and tenant root from
that variable. `VITE_API_BASE_URL`, `VITE_TENANT_ROOT_DOMAINS`,
`PUBLIC_API_BASE_URL`, `TENANT_ROOT_DOMAINS`,
`TENANT_FRONTEND_BASE_URL_TEMPLATE`, and `CORS_ALLOWED_ORIGIN_PATTERNS` are
reserved for genuinely non-standard layouts.

Changing to another standard domain requires changing `ROOT_DOMAIN` in the
backend environment and `VITE_ROOT_DOMAIN` in Vercel, restarting the backend,
and redeploying the frontend. No application source change is required. DNS
records and provider domain associations must also be changed because they are
external infrastructure rather than application environment.

## Vercel configuration

The tracked `vercel.json` supplies the Vite SPA fallback so direct visits and
refreshes of `/interview/...`, `/candidate/...`, and protected application
routes serve `index.html`.

In Vercel:

1. Import `mutex-web-service`.
2. Set `VITE_ROOT_DOMAIN=cort-ai.in` for Production.
3. Add `cort-ai.in` to the project.
4. Add each temporary test tenant hostname, such as `acme.cort-ai.in`, to the
   same project.
5. Redeploy after changing a Vite environment variable.

## DNS arrangement for temporary testing

Keep `cort-ai.in` on Cloudflare authoritative nameservers so the named tunnel
can publish `api.cort-ai.in`. Configure the apex and each temporary tenant
hostname with the exact DNS target shown by Vercel, using DNS-only records.
The explicit `api.cort-ai.in` tunnel record takes precedence over other host
records.

Add temporary tenant hostnames individually rather than adding
`*.cort-ai.in` to Vercel. Vercel normally requires its own authoritative
nameservers for a first-level wildcard certificate, while a Cloudflare Tunnel
on the Free/Pro full-zone setup requires Cloudflare authoritative DNS. The two
requirements conflict. Explicit Vercel hostnames use normal per-host
certificates and avoid that conflict for testing.

For every test tenant created by a platform administrator:

1. note the exact tenant subdomain;
2. add `<subdomain>.cort-ai.in` to the Vercel project;
3. create the DNS-only record requested by Vercel in Cloudflare DNS;
4. wait for Vercel to report a valid configuration and TLS certificate before
   sending invitations.

## Cloudflare named tunnel

Create a named tunnel rather than a random `trycloudflare.com` quick tunnel.
Its published application route must be:

```text
Hostname: api.cort-ai.in
Service:  http://localhost:8080
```

The browser-facing endpoint is HTTPS, but the tunnel-to-Spring origin is HTTP.
Configuring `https://localhost:8080` sends TLS bytes to Tomcat's HTTP connector
and produces `Invalid character found in method name` errors.

Do not put Cloudflare Access authentication in front of the API hostname.
Candidate public invitation endpoints and authenticated REST/WebSocket traffic
must reach the application directly.
