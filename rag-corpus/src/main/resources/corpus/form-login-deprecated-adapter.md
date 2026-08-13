# Configuring Form Login with WebSecurityConfigurerAdapter

This covers form login in Spring Security 5.x, where security configuration is written by extending
`WebSecurityConfigurerAdapter` and overriding `configure(HttpSecurity)`.

## The adapter

```java
@Configuration
@EnableWebSecurity
public class SecurityConfig extends WebSecurityConfigurerAdapter {

    @Override
    protected void configure(HttpSecurity http) throws Exception {
        http
            .authorizeRequests()
                .antMatchers("/", "/register", "/css/**").permitAll()
                .anyRequest().authenticated()
                .and()
            .formLogin()
                .loginPage("/login")
                .loginProcessingUrl("/perform-login")
                .defaultSuccessUrl("/dashboard", true)
                .failureUrl("/login?error")
                .and()
            .logout()
                .logoutUrl("/perform-logout")
                .logoutSuccessUrl("/login?logout");
    }
}
```

Each configurer returns the `HttpSecurity` instance, so sections are chained with `and()`.
`antMatchers()` does path matching and `authorizeRequests()` opens the authorization section.

## Wiring the user store

The adapter exposes a second `configure` overload taking an `AuthenticationManagerBuilder`, which is
where the `UserDetailsService` and `PasswordEncoder` are registered:

```java
@Override
protected void configure(AuthenticationManagerBuilder auth) throws Exception {
    auth.userDetailsService(userDetailsService)
        .passwordEncoder(passwordEncoder());
}

@Bean
public PasswordEncoder passwordEncoder() {
    return new BCryptPasswordEncoder();
}
```

## Exposing the AuthenticationManager

Other components that need the `AuthenticationManager` get it by overriding the bean method:

```java
@Override
@Bean
public AuthenticationManager authenticationManagerBean() throws Exception {
    return super.authenticationManagerBean();
}
```

## Ignoring static resources

Assets are excluded from the filter chain entirely through the `WebSecurity` overload:

```java
@Override
public void configure(WebSecurity web) {
    web.ignoring().antMatchers("/css/**", "/js/**", "/images/**");
}
```

## Form fields

The login form must POST `username` and `password` to the processing URL. CSRF protection applies to
that POST, so the hidden `_csrf` field has to be present or the request is rejected with a 403 that
looks like a credentials failure.
