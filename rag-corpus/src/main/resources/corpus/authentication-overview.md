# Authentication in Spring Security: An Overview

Authentication answers the question *who is making this request*. Spring Security models it with a small
set of collaborating types, and every login mechanism — form login, HTTP Basic, OAuth2 login, JWT
bearer tokens — is an implementation of the same shape.

## The core types

**`Authentication`** holds the principal, the credentials, and the granted authorities. Before login it
represents a request to authenticate; after login it represents the established identity.

**`AuthenticationManager`** takes an unauthenticated `Authentication` and either returns a fully
populated one or throws an `AuthenticationException`. The standard implementation,
`ProviderManager`, delegates to a list of `AuthenticationProvider` instances until one of them
recognises the token type.

**`SecurityContextHolder`** is where the current `Authentication` lives. It is backed by a `ThreadLocal`
by default, which is why `SecurityContextHolder.getContext().getAuthentication()` works anywhere in the
request without being passed down through method arguments.

**`UserDetailsService`** loads user data by username. It is the seam most applications implement to
connect Spring Security to their own user table.

## The filter chain

Every request passes through a chain of servlet filters before reaching your controller. Each
authentication mechanism contributes a filter that looks for its own kind of credentials, and ignores
the request if it does not find them.

- `UsernamePasswordAuthenticationFilter` — reads form parameters from a login POST
- `BasicAuthenticationFilter` — reads the HTTP `Authorization: Basic` header
- `BearerTokenAuthenticationFilter` — reads `Authorization: Bearer` for resource servers
- `OAuth2LoginAuthenticationFilter` — handles the redirect back from an external provider
- `AnonymousAuthenticationFilter` — populates an anonymous identity when nothing else did

`ExceptionTranslationFilter` sits near the end. When an authenticated user lacks the required
authority it returns 403; when nobody is authenticated at all it starts the configured
`AuthenticationEntryPoint`, which is what actually sends the browser to the login page.

## Authentication versus authorization

Authentication establishes identity. Authorization decides what that identity may do, and is configured
separately through request matchers on the filter chain or through method security annotations. The two
are independent: a correctly authenticated user can still be denied, and this is the source of most
confusion when a 403 appears after a successful login.

## Sessions and statelessness

By default a successful authentication is stored in the HTTP session, so subsequent requests do not
re-authenticate. APIs that authenticate on every request with a token should set the session creation
policy to stateless, which stops Spring Security from creating a session it will never read.

## Password storage

Passwords are never compared in plaintext. A `PasswordEncoder` bean — bcrypt, scrypt, or argon2 —
hashes the submitted password and compares it against the stored hash. `DelegatingPasswordEncoder` reads
an algorithm prefix such as `{bcrypt}` from the stored value, which is what makes migrating between
algorithms possible without invalidating existing passwords.

## Choosing a mechanism

Browser applications with their own user table use form login. Browser applications that delegate
identity to an external provider use OAuth2 login. Machine-to-machine APIs validate bearer tokens as a
resource server. These are not mutually exclusive — a single application commonly configures several
filter chains, each matching a different set of paths.
