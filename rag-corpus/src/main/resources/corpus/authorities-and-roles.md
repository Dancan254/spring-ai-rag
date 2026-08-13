# Authorities, Roles, and the ROLE_ Prefix

Spring Security has exactly one concept: a `GrantedAuthority`, which is a string. "Role" is a naming
convention on top of it — an authority that happens to start with `ROLE_`. Most authorization bugs in
Spring Security trace back to that sentence not being understood.

## The two families of check

| Expression | Looks for the authority |
|---|---|
| `hasRole("ADMIN")` | `ROLE_ADMIN` |
| `hasAuthority("ADMIN")` | `ADMIN` |
| `hasRole("ROLE_ADMIN")` | `ROLE_ROLE_ADMIN` |

The third row is the bug. It compiles, it starts, and it denies everyone, because the prefix is added
for you and you added it too.

## Where the prefix comes from

Nothing adds `ROLE_` when authorities are stored or loaded. Your `UserDetailsService` decides:

```java
new SimpleGrantedAuthority("ROLE_" + role.getName())
```

The rule is only that the stored value and the check must agree. Store `ADMIN` and check
`hasRole("ADMIN")`, or store `ADMIN` and check `hasAuthority("ADMIN")` — but if you store `ADMIN` and
check `hasRole("ADMIN")`, the check looks for `ROLE_ADMIN` and fails.

## Scopes are authorities too

An OAuth2 resource server converts each entry in the token's `scope` claim into an authority prefixed
`SCOPE_`:

```java
.requestMatchers("/api/orders").hasAuthority("SCOPE_orders:write")
```

There is no `hasScope()`. `hasAuthority("SCOPE_...")` is the idiom.

## Roles are not permissions

`hasRole("ADMIN")` scattered across a codebase makes "what can an admin do?" unanswerable without
grepping. Granting fine-grained authorities (`orders:write`, `users:delete`) and mapping roles to sets
of them keeps the checks stable while the role definitions move.

## Changing the prefix

`GrantedAuthorityDefaults` changes the prefix globally:

```java
@Bean
static GrantedAuthorityDefaults grantedAuthorityDefaults() {
    return new GrantedAuthorityDefaults("PERM_");
}
```

It must be `static`, because it has to exist before the method security infrastructure is created. A
non-static declaration is ignored silently — the prefix stays `ROLE_` and nothing reports why.
