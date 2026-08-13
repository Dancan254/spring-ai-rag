# Enabling Method Security with @EnableGlobalMethodSecurity

Method-level authorization in Spring Security 5.x is switched on with `@EnableGlobalMethodSecurity`,
which takes a flag per annotation family.

## Enabling it

```java
@Configuration
@EnableGlobalMethodSecurity(prePostEnabled = true, securedEnabled = true, jsr250Enabled = true)
public class MethodSecurityConfig extends GlobalMethodSecurityConfiguration {
}
```

- `prePostEnabled` turns on `@PreAuthorize` and `@PostAuthorize`
- `securedEnabled` turns on Spring's `@Secured`
- `jsr250Enabled` turns on `@RolesAllowed` and `@PermitAll`

All three default to `false`, so an annotation with no matching flag is silently ignored — the method
runs, unprotected, with no warning.

## Customising the expression handler

Custom SpEL functions are registered by extending `GlobalMethodSecurityConfiguration` and overriding
the expression handler:

```java
@Override
protected MethodSecurityExpressionHandler createExpressionHandler() {
    var handler = new DefaultMethodSecurityExpressionHandler();
    handler.setPermissionEvaluator(new CustomPermissionEvaluator());
    return handler;
}
```

## Using the annotations

```java
@PreAuthorize("hasRole('ADMIN')")
public void deleteAccount(Long accountId) { }

@Secured("ROLE_ADMIN")
public void archiveAccount(Long accountId) { }

@RolesAllowed("ADMIN")
public void restoreAccount(Long accountId) { }
```

`hasRole('ADMIN')` matches the authority `ROLE_ADMIN` — the prefix is added for you. `@Secured` and
`@RolesAllowed` take the full authority name including the prefix, which is a frequent source of rules
that never match.

## Proxying

Method security is applied with Spring AOP proxies. A call to an annotated method from inside the same
class does not pass through the proxy, so the annotation has no effect. `private` and `final` methods
cannot be advised at all.

A denied call throws `AccessDeniedException`, which becomes a 403 inside a web request and an ordinary
propagating exception anywhere else.
