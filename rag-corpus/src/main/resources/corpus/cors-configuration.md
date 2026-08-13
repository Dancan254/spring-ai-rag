# Configuring CORS

Cross-Origin Resource Sharing controls which browser origins may call your API. It is a browser
mechanism: a non-browser client ignores it entirely, so CORS is not a security control, it is a
same-origin policy relaxation.

## Wiring it into the filter chain

```java
@Bean
SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
    return http
            .cors(Customizer.withDefaults())
            .authorizeHttpRequests(authorize -> authorize.anyRequest().authenticated())
            .build();
}

@Bean
CorsConfigurationSource corsConfigurationSource() {
    var configuration = new CorsConfiguration();
    configuration.setAllowedOrigins(List.of("https://app.example.com"));
    configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE"));
    configuration.setAllowedHeaders(List.of("Authorization", "Content-Type"));
    configuration.setAllowCredentials(true);

    var source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/**", configuration);
    return source;
}
```

`cors(Customizer.withDefaults())` tells the filter chain to pick up the `CorsConfigurationSource` bean.
Without that line the bean exists and is never consulted.

## Why preflight fails before authentication

A browser sends an `OPTIONS` preflight with no credentials. If the filter chain requires authentication
for every request, the preflight is rejected with a 401 and the real request is never sent — the
browser reports a CORS error for what is actually an authorization problem.

Spring Security's CORS filter runs early and answers preflights before authorization for exactly this
reason, which is why it must be configured on the security chain and not only on MVC.

## Wildcards and credentials

`setAllowCredentials(true)` cannot be combined with `setAllowedOrigins(List.of("*"))` — the
specification forbids it and Spring throws at runtime. Use `setAllowedOriginPatterns` when you need
pattern matching with credentials.

## Not a substitute for authorization

Restricting origins stops a browser on another site from reading your responses. It does nothing about
`curl`, a mobile app, or a server. Authorization rules still have to exist.
