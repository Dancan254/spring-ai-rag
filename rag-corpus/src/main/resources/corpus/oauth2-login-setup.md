# Configuring OAuth2 Login in Spring Security

OAuth2 Login lets users authenticate with an external identity provider — Google, GitHub, Okta, Keycloak
— instead of a username and password stored in your own database. Spring Security implements this as an
OAuth2 Authorization Code flow with the application acting as the client.

## Adding the dependency

```xml
<dependency>
  <groupId>org.springframework.boot</groupId>
  <artifactId>spring-boot-starter-oauth2-client</artifactId>
</dependency>
```

The starter pulls in the OAuth2 client support and its autoconfiguration. Nothing else is required to
get a working login page.

## Registering a client

Every provider you want to log in with is a *client registration*. Configure them under
`spring.security.oauth2.client.registration`:

```yaml
spring:
  security:
    oauth2:
      client:
        registration:
          github:
            client-id: ${GITHUB_CLIENT_ID}
            client-secret: ${GITHUB_CLIENT_SECRET}
            scope: read:user
          google:
            client-id: ${GOOGLE_CLIENT_ID}
            client-secret: ${GOOGLE_CLIENT_SECRET}
            scope: openid,profile,email
```

Google, GitHub, Facebook, and Okta are known to Spring Security, so their endpoint URLs are filled in
for you. For any other provider, add a matching `spring.security.oauth2.client.provider` block with the
authorization URI, token URI, and user-info URI.

## Configuring the security filter chain

Register a `SecurityFilterChain` bean and enable OAuth2 login on it. This is the current, supported way
to configure OAuth2 login:

```java
@Configuration
@EnableWebSecurity
public class SecurityConfiguration {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers("/", "/error", "/webjars/**").permitAll()
                        .anyRequest().authenticated())
                .oauth2Login(oauth2 -> oauth2
                        .loginPage("/login")
                        .defaultSuccessUrl("/dashboard", true))
                .logout(logout -> logout.logoutSuccessUrl("/"))
                .build();
    }
}
```

The lambda DSL is the only DSL. The `and()` chaining style and the `authorizeRequests()` matcher method
were removed; use `authorizeHttpRequests()` and separate lambda blocks.

## Reading the authenticated user

Once login succeeds, the authentication holds an `OAuth2User`. Inject it with `@AuthenticationPrincipal`:

```java
@GetMapping("/dashboard")
String dashboard(@AuthenticationPrincipal OAuth2User principal, Model model) {
    model.addAttribute("name", principal.getAttribute("name"));
    return "dashboard";
}
```

For OpenID Connect providers such as Google, the principal is an `OidcUser`, which additionally exposes
the ID token and its claims.

## Mapping provider roles to authorities

By default every OAuth2 user is granted `ROLE_USER` plus a `SCOPE_*` authority per granted scope. To
derive your own authorities from provider claims, register a `GrantedAuthoritiesMapper` bean, or supply
a custom `OAuth2UserService` when you need to load additional data about the user at login time.

## Redirect URIs

The default redirect URI template is `{baseUrl}/login/oauth2/code/{registrationId}`, so a registration
named `github` must have `http://localhost:8080/login/oauth2/code/github` whitelisted in the provider's
console. A mismatch here is the most common cause of a failed login, and the provider — not your
application — reports the error.
