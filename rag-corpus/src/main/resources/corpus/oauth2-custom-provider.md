# Registering a Provider Spring Security Doesn't Know

Google, GitHub, Facebook, and Okta have their endpoints built in, so a registration only needs a client
id and secret. Everything else — Keycloak, Auth0, Azure Entra ID, an in-house authorization server —
needs a matching `provider` block.

## With OIDC discovery

If the provider publishes a discovery document, one property is enough:

```yaml
spring:
  security:
    oauth2:
      client:
        registration:
          keycloak:
            client-id: ${KEYCLOAK_CLIENT_ID}
            client-secret: ${KEYCLOAK_CLIENT_SECRET}
            scope: openid,profile,email
        provider:
          keycloak:
            issuer-uri: https://auth.example.com/realms/demo
```

Spring Security fetches `/.well-known/openid-configuration` from the issuer at startup and fills in the
authorization, token, JWK set, and user-info endpoints.

Because it happens at **startup**, an unreachable provider prevents the application from booting. That
surprises people in CI, where the auth server usually is not running.

## Without discovery

A plain OAuth2 provider has no discovery document, so every endpoint is spelled out:

```yaml
        provider:
          gitlab:
            authorization-uri: https://gitlab.com/oauth/authorize
            token-uri: https://gitlab.com/oauth/token
            user-info-uri: https://gitlab.com/api/v4/user
            user-name-attribute: username
```

`user-name-attribute` names the field in the user-info response that becomes `Authentication.getName()`.
Get it wrong and the principal's name is null, which shows up much later as an unhelpful NPE in a
template rather than as a configuration error.

## The registration id

The key under `registration` is the registration id, and it appears in the default redirect URI
template `{baseUrl}/login/oauth2/code/{registrationId}`. Renaming `keycloak` to `sso` changes the
callback URL, which then has to be updated at the provider as well.

## Scopes

The `scope` list is what the consent screen shows and what the token is granted. `openid` is what makes
the exchange OIDC rather than plain OAuth2 — omit it and there is no ID token, so `OidcUser` is not
available and only `OAuth2User` is.
