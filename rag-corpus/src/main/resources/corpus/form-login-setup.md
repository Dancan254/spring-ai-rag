# Configuring Form Login in Spring Security

Form login authenticates a user from a username and password submitted by an HTML form, against
credentials your own application stores. It is the default mechanism for browser applications that do
not delegate identity to an external provider.

## Enabling the defaults

With `spring-boot-starter-security` on the classpath and no configuration at all, Spring Security
secures every endpoint and generates a login page at `/login`. That default is useful for a first run
and nothing else — the generated user's password is printed to the console on startup and regenerated
every restart.

## Configuring the filter chain

```java
@Configuration
@EnableWebSecurity
public class SecurityConfiguration {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers("/", "/register", "/css/**").permitAll()
                        .anyRequest().authenticated())
                .formLogin(form -> form
                        .loginPage("/login")
                        .loginProcessingUrl("/perform-login")
                        .defaultSuccessUrl("/dashboard", true)
                        .failureUrl("/login?error"))
                .logout(logout -> logout
                        .logoutUrl("/perform-logout")
                        .logoutSuccessUrl("/login?logout"))
                .build();
    }
}
```

`loginPage` is the URL that renders your form. `loginProcessingUrl` is the URL the form POSTs to, and it
is handled by Spring Security itself — you never write a controller for it. The form must submit fields
named `username` and `password` unless you rename them explicitly.

## Loading users

Supply a `UserDetailsService` that reads from your own storage, plus a `PasswordEncoder`:

```java
@Bean
UserDetailsService userDetailsService(UserRepository userRepository) {
    return username -> userRepository.findByUsername(username)
            .map(user -> User.withUsername(user.getUsername())
                    .password(user.getPasswordHash())
                    .authorities(user.getRoles().toArray(String[]::new))
                    .build())
            .orElseThrow(() -> new UsernameNotFoundException(username));
}

@Bean
PasswordEncoder passwordEncoder() {
    return PasswordEncoderFactories.createDelegatingPasswordEncoder();
}
```

Stored hashes carry an algorithm prefix such as `{bcrypt}`, which lets the delegating encoder verify old
hashes while writing new ones with a current algorithm.

## Remember-me

Enable a remember-me cookie so a returning user is not asked to log in on every visit. The persistent
variant stores a series token per user and detects cookie theft; the simpler hash-based variant needs no
storage but cannot be revoked before expiry.

## CSRF

CSRF protection is on by default and applies to every state-changing request, including the login POST.
A Thymeleaf form built with `th:action` includes the token automatically. A hand-written HTML form must
include the hidden `_csrf` field, and omitting it produces a 403 that looks like a credentials failure
but is not one.
