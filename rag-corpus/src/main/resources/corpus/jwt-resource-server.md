# Validating JWTs as an OAuth2 Resource Server

A resource server is an API that accepts an access token issued by an authorization server, validates
it, and derives the caller's identity and authorities from it. It never sees a password and never
renders a login page.

## Adding the dependency

```xml
<dependency>
  <groupId>org.springframework.boot</groupId>
  <artifactId>spring-boot-starter-oauth2-resource-server</artifactId>
</dependency>
```

## Pointing at the issuer

```yaml
spring:
  security:
    oauth2:
      resourceserver:
        jwt:
          issuer-uri: https://auth.example.com/realms/demo
```

With `issuer-uri` set, Spring Security fetches the provider's OpenID configuration at startup, reads the
JWK Set URI from it, and builds a `JwtDecoder` that caches signing keys and refreshes them when an
unknown key id appears. Setting `jwk-set-uri` directly skips the discovery call, which is what you want
when the authorization server is not reachable during startup.

## Configuring the filter chain

```java
@Bean
SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
    return http
            .authorizeHttpRequests(authorize -> authorize
                    .requestMatchers("/actuator/health").permitAll()
                    .anyRequest().authenticated())
            .oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()))
            .sessionManagement(session -> session
                    .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .csrf(CsrfConfigurer::disable)
            .build();
}
```

Statelessness matters: without it Spring Security creates an HTTP session per request that nothing ever
reads. CSRF protection is unnecessary when credentials arrive in an `Authorization` header rather than a
cookie, because a cross-site request cannot set that header.

## What gets validated

The decoder checks the signature against the published keys, the `exp` and `nbf` timestamps with a small
clock skew allowance, and the `iss` claim against the configured issuer. Audience is *not* validated by
default — add an `OAuth2TokenValidator` for the `aud` claim if more than one API trusts the same
authorization server, or any token minted for a different service will be accepted by yours.

## Mapping claims to authorities

By default each entry in the `scope` claim becomes a `SCOPE_*` authority. Providers that carry roles in
a custom claim need a converter:

```java
@Bean
JwtAuthenticationConverter jwtAuthenticationConverter() {
    var authorities = new JwtGrantedAuthoritiesConverter();
    authorities.setAuthoritiesClaimName("roles");
    authorities.setAuthorityPrefix("ROLE_");

    var converter = new JwtAuthenticationConverter();
    converter.setJwtGrantedAuthoritiesConverter(authorities);
    return converter;
}
```

## Reading the token

Inject the decoded token with `@AuthenticationPrincipal Jwt jwt` and read claims from it. The
`Authentication` in the security context is a `JwtAuthenticationToken`, so the raw token remains
available for downstream propagation.

## Opaque tokens

When the authorization server issues reference tokens rather than JWTs, configure
`spring.security.oauth2.resourceserver.opaquetoken` instead. Validation becomes a network call to the
introspection endpoint on every request, which is a correctness win and a latency cost.
