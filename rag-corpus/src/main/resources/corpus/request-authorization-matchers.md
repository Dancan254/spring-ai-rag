# Matching Requests for Authorization Rules

Authorization rules on the filter chain map a request pattern to a requirement. The API for expressing
them changed in Spring Security 6, and both halves of the change bite.

## The current API

```java
@Bean
SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
    return http
            .authorizeHttpRequests(authorize -> authorize
                    .requestMatchers("/public/**").permitAll()
                    .requestMatchers("/admin/**").hasRole("ADMIN")
                    .requestMatchers(HttpMethod.POST, "/api/orders").hasAuthority("SCOPE_orders:write")
                    .anyRequest().authenticated())
            .build();
}
```

`authorizeHttpRequests()` replaced `authorizeRequests()`, and `requestMatchers()` replaced
`antMatchers()`, `mvcMatchers()`, and `regexMatchers()`. The old methods were removed, not deprecated,
so 5.x configuration does not compile.

## Order matters, and it is first-match-wins

Rules are evaluated top to bottom and the first match decides. This means the general rule must come
last:

```java
.requestMatchers("/admin/**").hasRole("ADMIN")
.anyRequest().authenticated()      // correct: catch-all at the bottom
```

Put `anyRequest()` first and every later rule is dead code. Spring Security detects this particular
mistake and fails at startup rather than silently allowing it.

## Every request needs a rule

If a request matches no rule at all, the chain rejects it. There is no implicit permit. Adding a new
endpoint under a path no rule covers produces a 403 that looks like a bug in the endpoint.

## hasRole versus hasAuthority

`hasRole("ADMIN")` checks for the authority `ROLE_ADMIN` — the prefix is prepended for you.
`hasAuthority("ADMIN")` checks for exactly `ADMIN`. Writing `hasRole("ROLE_ADMIN")` looks for
`ROLE_ROLE_ADMIN` and denies everything.

## Servlet path gotcha

`requestMatchers("/orders")` matches against the path within the application. When the dispatcher
servlet is mapped somewhere other than `/`, the context and servlet path are stripped before matching,
so rules should not include them.
