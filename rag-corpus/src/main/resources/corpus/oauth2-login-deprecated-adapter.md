# Setting Up OAuth2 Login with WebSecurityConfigurerAdapter

This guide covers configuring OAuth2 login in Spring Security 5.x, where security configuration is
written by extending `WebSecurityConfigurerAdapter` and overriding its `configure` methods.

## Adding the dependency

```xml
<dependency>
  <groupId>org.springframework.boot</groupId>
  <artifactId>spring-boot-starter-oauth2-client</artifactId>
</dependency>
```

## Registering a client

Client registrations are configured under `spring.security.oauth2.client.registration`. Each provider
you want to log in with gets its own entry with a client id and client secret:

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
```

## Configuring the adapter

Extend `WebSecurityConfigurerAdapter`, annotate the class with `@EnableWebSecurity`, and override
`configure(HttpSecurity)` to enable OAuth2 login:

```java
@Configuration
@EnableWebSecurity
public class SecurityConfig extends WebSecurityConfigurerAdapter {

    @Override
    protected void configure(HttpSecurity http) throws Exception {
        http
            .authorizeRequests()
                .antMatchers("/", "/error", "/webjars/**").permitAll()
                .anyRequest().authenticated()
                .and()
            .oauth2Login()
                .loginPage("/login")
                .defaultSuccessUrl("/dashboard", true)
                .and()
            .logout()
                .logoutSuccessUrl("/");
    }
}
```

Note the `and()` chaining between blocks — each configurer returns the `HttpSecurity` instance so the
next section can be appended. `antMatchers()` is used for path matching, and `authorizeRequests()`
opens the authorization section.

## Exposing the AuthenticationManager

When another part of the application needs the `AuthenticationManager`, override the
`authenticationManagerBean()` method and mark it as a bean:

```java
@Override
@Bean
public AuthenticationManager authenticationManagerBean() throws Exception {
    return super.authenticationManagerBean();
}
```

## Ignoring static resources

Static assets are excluded from the filter chain entirely by overriding the `WebSecurity` variant of
`configure`:

```java
@Override
public void configure(WebSecurity web) {
    web.ignoring().antMatchers("/css/**", "/js/**", "/images/**");
}
```

## Reading the authenticated user

After a successful login the principal is an `OAuth2User` and can be injected into controller methods
with `@AuthenticationPrincipal`:

```java
@GetMapping("/dashboard")
public String dashboard(@AuthenticationPrincipal OAuth2User principal, Model model) {
    model.addAttribute("name", principal.getAttribute("name"));
    return "dashboard";
}
```

## Multiple configurations

When an application needs more than one filter chain — an API section and a browser section, for
example — declare several `WebSecurityConfigurerAdapter` classes and order them with `@Order`. The
adapter with the lowest order value is consulted first, and its `antMatcher()` decides which requests
it applies to.

## Redirect URIs

The default redirect URI template is `{baseUrl}/login/oauth2/code/{registrationId}`, so the registration
named `github` expects `http://localhost:8080/login/oauth2/code/github` to be registered with the
provider.
