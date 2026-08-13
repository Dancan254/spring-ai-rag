# Security Response Headers

Spring Security writes a set of response headers by default. They instruct the browser to behave more
defensively and cost nothing.

## The defaults

```
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
X-Content-Type-Options: nosniff
X-Frame-Options: DENY
Strict-Transport-Security: max-age=31536000 ; includeSubDomains   (HTTPS only)
```

- `nosniff` stops the browser guessing a response's content type, which is how an uploaded file becomes
  executable script.
- `X-Frame-Options: DENY` blocks framing, defeating clickjacking.
- HSTS tells the browser to refuse plain HTTP for this host from now on. It is only sent over HTTPS —
  sending it over HTTP would let an attacker poison it.

## Content Security Policy

CSP is not on by default, because a wrong policy breaks the page:

```java
http.headers(headers -> headers
        .contentSecurityPolicy(csp -> csp
                .policyDirectives("default-src 'self'; script-src 'self'; object-src 'none'")));
```

CSP is the most effective mitigation against XSS. Roll it out with `contentSecurityPolicyReportOnly`
first, collect violations, then enforce.

## Frames from your own origin

```java
http.headers(headers -> headers
        .frameOptions(frame -> frame.sameOrigin()));
```

This is what the H2 console needs. `frameOptions(disable())` is the version people paste from forums,
and it turns clickjacking protection off everywhere rather than just permitting same-origin frames.

## Caching

The aggressive no-store default exists so authenticated pages are not left in the browser cache for the
next person on a shared machine. Static assets served through the security chain inherit it, which is
usually the reason "my CSS isn't caching" — serve assets outside the chain instead of weakening the
header.
