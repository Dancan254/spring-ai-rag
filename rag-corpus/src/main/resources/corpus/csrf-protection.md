# CSRF Protection

Cross-Site Request Forgery protection is enabled by default and applies to every state-changing HTTP
method — POST, PUT, PATCH, DELETE. GET, HEAD, OPTIONS and TRACE are exempt because they are supposed
to be safe.

## How it works

Spring Security issues a token per session, and expects it back on every unsafe request. A browser will
happily attach your cookies to a request initiated by another site; it will not know the token. That
asymmetry is the whole defence.

## Server-rendered forms

Thymeleaf forms built with `th:action` include the hidden field automatically. A hand-written form must
add it:

```html
<input type="hidden" name="_csrf" th:value="${_csrf.token}"/>
```

Omitting it produces a **403** on submit. This is the single most common cause of "my login form
doesn't work" — the credentials were never even checked.

## Single-page applications

A JavaScript client cannot read an `HttpOnly` cookie, so the token is published through a readable one:

```java
http.csrf(csrf -> csrf
        .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse()));
```

The client reads `XSRF-TOKEN` and echoes it back in the `X-XSRF-TOKEN` header.

## When to disable it

Disabling CSRF is correct for a stateless API authenticated by a bearer token:

```java
http.csrf(CsrfConfigurer::disable);
```

The reasoning is specific: CSRF exists because browsers attach **cookies** automatically. Nothing
attaches an `Authorization` header automatically, so a cross-site request cannot forge one. If any part
of your API authenticates by cookie or session, that reasoning does not apply and CSRF must stay on.

"It's an API" is not by itself a reason to disable CSRF. "It authenticates by header, never by cookie"
is.

## Logout

Logout is a state change, so it must be a POST carrying the token. Configuring logout as a GET link is
a common workaround that reintroduces the vulnerability.
