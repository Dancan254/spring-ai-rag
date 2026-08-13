# Remember-Me Authentication

Remember-me keeps a user logged in across browser restarts by issuing a long-lived cookie that can
re-establish authentication after the session is gone.

## Hash-based tokens

```java
http.rememberMe(remember -> remember
        .key("a-long-random-secret")
        .tokenValiditySeconds(1209600));
```

The cookie holds username, expiry, and an MD5 hash of those plus the password hash and the secret key.
Nothing is stored server-side.

Two consequences follow. Changing a user's password invalidates their remember-me cookies, because the
password hash is part of the signature — usually desirable. And a stolen cookie **cannot be revoked**;
it works until it expires. Changing the `key` invalidates every token for every user at once, which is
the only blunt instrument available.

## Persistent tokens

```java
@Bean
PersistentTokenRepository tokenRepository(DataSource dataSource) {
    var repository = new JdbcTokenRepositoryImpl();
    repository.setDataSource(dataSource);
    return repository;
}

http.rememberMe(remember -> remember
        .tokenRepository(tokenRepository)
        .tokenValiditySeconds(1209600));
```

Each cookie carries a series identifier and a token value. The token is replaced on every use while the
series stays the same. If a stolen cookie is used, the legitimate browser then presents an outdated
token for a known series — Spring Security detects the mismatch, treats it as theft, and invalidates
the whole series. That detection is the reason to prefer this variant.

It needs a table:

```sql
create table persistent_logins (
    username varchar(64) not null,
    series varchar(64) primary key,
    token varchar(64) not null,
    last_used timestamp not null
);
```

## The trust level

Remember-me produces a `RememberMeAuthenticationToken`, which is deliberately weaker than a fresh
login. Sensitive operations should demand a real authentication:

```java
.requestMatchers("/account/**").fullyAuthenticated()
```

`fullyAuthenticated()` accepts a session login and rejects remember-me; `authenticated()` accepts both.
Password changes and payment details belong behind the former.
