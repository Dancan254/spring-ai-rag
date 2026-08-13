# HTTP Basic Authentication

HTTP Basic sends the username and password on every request, base64-encoded in the `Authorization`
header. Base64 is encoding, not encryption — Basic over plain HTTP transmits credentials in effectively
readable form, so it requires TLS without exception.

## Enabling it

```java
@Bean
SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
    return http
            .authorizeHttpRequests(authorize -> authorize.anyRequest().authenticated())
            .httpBasic(Customizer.withDefaults())
            .sessionManagement(session -> session
                    .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .csrf(CsrfConfigurer::disable)
            .build();
}
```

## The browser popup

An unauthenticated request gets a 401 with `WWW-Authenticate: Basic realm="Realm"`, which is what makes
the browser show its native credentials dialog. That dialog cannot be styled and cannot be dismissed
into a proper login page, which is why Basic is unsuitable for a public-facing UI and fine for an
internal tool or a health endpoint.

To suppress the popup while keeping Basic for programmatic clients, replace the entry point:

```java
http.httpBasic(basic -> basic
        .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)));
```

## Cost per request

Every request re-runs password hashing. With bcrypt tuned to ~500ms, Basic on a hot endpoint is a
self-inflicted denial of service. This is the main practical argument for exchanging credentials for a
token once and validating the token instead.

## Where it still fits

Actuator endpoints, service-to-service calls inside a trusted network, and scripts. It is the simplest
thing that works, requires no token infrastructure, and is understood by every HTTP client:

```bash
curl -u user:password https://api.example.com/health
```

## Combining with form login

Configuring both `httpBasic()` and `formLogin()` on one chain is legal — the browser gets redirected to
the form, an API client sends the header. Whichever entry point is configured last wins for the
unauthenticated case.
