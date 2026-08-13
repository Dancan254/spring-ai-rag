# Method Security in Spring Security

Request-level rules on the filter chain protect URLs. Method security protects the methods themselves,
which matters because a service method is reachable from a scheduled job, a message listener, or another
controller that nobody remembered to secure.

## Enabling it

```java
@Configuration
@EnableMethodSecurity
public class MethodSecurityConfiguration {
}
```

`@EnableMethodSecurity` enables `@PreAuthorize` and `@PostAuthorize` by default. The older JSR-250
annotations (`@RolesAllowed`, `@PermitAll`) and Spring's `@Secured` are off unless explicitly switched
on with `jsr250Enabled` or `securedEnabled`.

## Pre-authorization

`@PreAuthorize` runs before the method and takes a SpEL expression:

```java
@PreAuthorize("hasRole('ADMIN')")
void deleteAccount(Long accountId) { }

@PreAuthorize("hasAuthority('SCOPE_accounts:write')")
void updateBalance(Long accountId, BigDecimal amount) { }

@PreAuthorize("#username == authentication.name")
UserProfile loadProfile(String username) { }
```

The last form is the useful one — it compares a method argument against the authenticated principal, so
a user can read their own profile and nobody else's without the service knowing what an
`Authentication` is.

Note that `hasRole('ADMIN')` matches the authority `ROLE_ADMIN`; the prefix is added for you. Passing
`hasRole('ROLE_ADMIN')` looks for `ROLE_ROLE_ADMIN` and silently denies everything.

## Post-authorization

`@PostAuthorize` runs after the method returns and can inspect the returned object through
`returnObject`:

```java
@PostAuthorize("returnObject.ownerId == authentication.name")
Document findDocument(Long documentId) { }
```

The method has already executed by the time the check runs, so anything it did — writes, external calls
— is not undone. Use it for reads only.

## Filtering collections

`@PreFilter` and `@PostFilter` remove elements from a collection rather than rejecting the call:

```java
@PostFilter("filterObject.ownerId == authentication.name")
List<Document> findAll() { }
```

This filters in memory after the query has already returned every row. On anything larger than a small
list, put the restriction in the query instead.

## How it works, and how it fails

Method security is implemented with Spring AOP proxies. Two consequences follow, and both are reported
as bugs regularly:

- A call to an annotated method from *within the same class* bypasses the proxy, so the annotation does
  nothing. Move the method to a separate bean.
- `private` and `final` methods cannot be proxied, and neither can methods on `final` classes when
  proxying by subclass.

A denied call throws `AccessDeniedException`. In a web request that becomes a 403; anywhere else — a
scheduled task, a listener — it propagates as an ordinary exception and will terminate the job unless
something catches it.
