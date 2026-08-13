# Loading Users from Your Own Database

`UserDetailsService` is the seam between Spring Security and your user table. It has one method:
username in, `UserDetails` out, or an exception.

## The implementation

```java
@Bean
UserDetailsService userDetailsService(UserRepository userRepository) {
    return username -> userRepository.findByUsername(username)
            .map(AppUserDetails::new)
            .orElseThrow(() -> new UsernameNotFoundException(username));
}
```

Returning `null` instead of throwing causes a `NullPointerException` deep inside the provider rather
than a clean authentication failure. Always throw.

## Mapping your entity

```java
public class AppUserDetails implements UserDetails {

    private final AppUser user;

    public AppUserDetails(AppUser user) {
        this.user = user;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return user.getRoles().stream()
                .map(role -> new SimpleGrantedAuthority("ROLE_" + role.getName()))
                .toList();
    }

    @Override
    public String getPassword() {
        return user.getPasswordHash();
    }

    @Override
    public String getUsername() {
        return user.getUsername();
    }

    @Override
    public boolean isEnabled() {
        return user.isActive();
    }
}
```

The `ROLE_` prefix matters: `hasRole("ADMIN")` looks for the authority `ROLE_ADMIN`. Store roles
without the prefix and add it here, or store them with it and don't — but be consistent, because a
mismatch denies everything with no error.

## Lazy loading

If roles are a lazy JPA association, loading them outside a transaction throws
`LazyInitializationException` during login. Fetch them eagerly in the query, or map to a detached
`UserDetails` inside the transaction.

## Account state flags

`isAccountNonLocked`, `isAccountNonExpired`, and `isCredentialsNonExpired` default to whatever you
return. Returning `false` from any of them blocks login with a distinct exception type, which is how
lockout and forced password rotation are implemented.

## Hiding whether a user exists

Spring Security converts `UsernameNotFoundException` into a generic `BadCredentialsException` by
default, so an attacker cannot enumerate usernames by comparing error messages.
