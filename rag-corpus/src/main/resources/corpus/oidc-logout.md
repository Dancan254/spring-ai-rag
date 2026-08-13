# Logout with OpenID Connect

Logging out of an application that uses OIDC login involves two sessions, not one: the local session
and the identity provider's. Clearing only the local one means the next login button click signs the
user straight back in with no prompt, which looks like logout is broken.

## Local logout

```java
http.logout(logout -> logout
        .logoutSuccessUrl("/")
        .invalidateHttpSession(true)
        .deleteCookies("JSESSIONID"));
```

This ends the application session and nothing else. The provider still considers the user signed in.

## RP-initiated logout

To end the provider session too, redirect the browser to the provider's end-session endpoint:

```java
@Bean
SecurityFilterChain securityFilterChain(HttpSecurity http,
                                        ClientRegistrationRepository registrations) throws Exception {
    var logoutSuccessHandler = new OidcClientInitiatedLogoutSuccessHandler(registrations);
    logoutSuccessHandler.setPostLogoutRedirectUri("{baseUrl}");

    return http
            .oauth2Login(Customizer.withDefaults())
            .logout(logout -> logout.logoutSuccessHandler(logoutSuccessHandler))
            .build();
}
```

The handler sends the browser to the provider with the ID token as `id_token_hint`, the provider ends
its session, and the user comes back to `postLogoutRedirectUri`.

That URI usually has to be registered with the provider in advance. An unregistered value is rejected
and the user is stranded on the provider's error page.

## Why the token hint matters

Without `id_token_hint` most providers show a "do you want to sign out?" confirmation instead of just
doing it. The hint identifies the session precisely enough to skip the prompt.

## Not every provider supports it

The end-session endpoint is published in the provider's discovery document as
`end_session_endpoint`. GitHub, being OAuth2 rather than OIDC, has none — for those, local logout is
all that is available, and it is worth telling users the provider session remains active.

## Back-channel logout

Back-channel logout lets the provider notify the application directly when a session ends elsewhere. It
is the only way to react to a logout the user performed at the provider rather than at your app.
