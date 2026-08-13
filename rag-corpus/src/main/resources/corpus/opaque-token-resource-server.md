# Validating Opaque Tokens as a Resource Server

Not every authorization server issues JWTs. Some issue reference tokens — opaque strings that carry no
claims and mean nothing without asking the issuer. Validating them uses OAuth2 Token Introspection
(RFC 7662) instead of signature checking.

## Configuration

```yaml
spring:
  security:
    oauth2:
      resourceserver:
        opaquetoken:
          introspection-uri: https://auth.example.com/oauth2/introspect
          client-id: ${INTROSPECTION_CLIENT_ID}
          client-secret: ${INTROSPECTION_CLIENT_SECRET}
```

```java
@Bean
SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
    return http
            .authorizeHttpRequests(authorize -> authorize.anyRequest().authenticated())
            .oauth2ResourceServer(oauth2 -> oauth2.opaqueToken(Customizer.withDefaults()))
            .sessionManagement(session -> session
                    .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .build();
}
```

The introspection endpoint is itself protected, which is why a client id and secret are required —
your resource server authenticates to the authorization server in order to ask about the token.

## The tradeoff against JWT

Introspection is a network call on **every request**. That is the cost. What you buy is immediate
revocation: a token cancelled at the authorization server stops working on the next request, whereas a
JWT remains valid until it expires because nothing consults the issuer.

Choose introspection when revocation latency matters more than request latency. Cache introspection
responses briefly if it does not.

## The principal

After validation the `Authentication` is a `BearerTokenAuthentication` and the principal is an
`OAuth2AuthenticatedPrincipal`, not a `Jwt`. Code written against `@AuthenticationPrincipal Jwt` does
not work here — the attributes are read through `getAttributes()` instead.

## Authorities

Each entry in the introspection response's `scope` claim becomes a `SCOPE_*` authority, matching the
JWT behaviour. Mapping other claims requires a custom `OpaqueTokenAuthenticationConverter`.

## Both at once

A resource server can accept both formats, but it needs an `AuthenticationManagerResolver` to decide
which validator applies per request — configuring both `jwt()` and `opaqueToken()` is rejected at
startup.
