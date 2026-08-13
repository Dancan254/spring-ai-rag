# Multiple Security Filter Chains

Applications that serve both a browser UI and a token-authenticated API need two different
authentication mechanisms. That means two filter chains, not one chain with conditionals.

## Declaring them

```java
@Bean
@Order(1)
SecurityFilterChain apiFilterChain(HttpSecurity http) throws Exception {
    return http
            .securityMatcher("/api/**")
            .authorizeHttpRequests(authorize -> authorize.anyRequest().authenticated())
            .oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()))
            .sessionManagement(session -> session
                    .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .csrf(CsrfConfigurer::disable)
            .build();
}

@Bean
@Order(2)
SecurityFilterChain webFilterChain(HttpSecurity http) throws Exception {
    return http
            .authorizeHttpRequests(authorize -> authorize
                    .requestMatchers("/", "/login").permitAll()
                    .anyRequest().authenticated())
            .formLogin(Customizer.withDefaults())
            .build();
}
```

## The two rules that matter

**`securityMatcher` decides which chain handles a request.** It is not the same as `requestMatchers`
inside `authorizeHttpRequests` — that one picks authorization rules *within* an already-selected chain.
Confusing the two is the usual reason a chain seems to be ignored.

**Only one chain runs.** Chains are consulted in `@Order` and the first whose `securityMatcher` matches
handles the request — completely. Rules in later chains are not consulted, not merged, not combined.

A chain with no `securityMatcher` matches everything, so it must have the highest order value and come
last. Put it first and it swallows every request, leaving the others dead.

## Debugging

```yaml
logging.level.org.springframework.security: DEBUG
```

The startup log lists each chain with its matcher and filters in order, which answers "why did my
request go to the wrong chain" faster than reading the configuration does.
