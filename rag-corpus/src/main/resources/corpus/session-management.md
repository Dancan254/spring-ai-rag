# Session Management

By default a successful authentication is stored in the HTTP session, so later requests are not
re-authenticated. Several behaviours hang off that, and APIs usually want none of them.

## Creation policy

```java
http.sessionManagement(session -> session
        .sessionCreationPolicy(SessionCreationPolicy.STATELESS));
```

| Policy | Meaning |
|---|---|
| `IF_REQUIRED` | default — create one when something needs it |
| `NEVER` | don't create one, but use an existing one |
| `STATELESS` | never create, never use — nothing is remembered between requests |

`STATELESS` is correct for a token-authenticated API. Without it, every request creates a session that
nothing ever reads, which wastes memory and quietly breaks horizontal scaling.

## Session fixation

On successful login Spring Security migrates the session to a new id by default. This defeats session
fixation, where an attacker plants a known session id before login and reuses it afterwards. The
default is `changeSessionId()` and there is rarely a reason to change it.

## Concurrent sessions

```java
http.sessionManagement(session -> session
        .maximumSessions(1)
        .maxSessionsPreventsLogin(false));
```

`maxSessionsPreventsLogin(false)` expires the oldest session when the limit is exceeded — logging in
elsewhere kicks out the previous device. Setting it to `true` inverts that: the new login is refused
instead. Concurrency control needs an `HttpSessionEventPublisher` bean to observe session destruction,
and without it the registry leaks entries and the limit misbehaves.

## Timeout

Session timeout is a servlet container setting, not a Spring Security one:

```yaml
server.servlet.session.timeout: 30m
```

## Sharing sessions across instances

An in-memory session dies with the instance holding it. Spring Session backs the store with Redis or
JDBC so any instance can serve any request — which is what makes sticky sessions unnecessary. This is
the usual alternative to going stateless when the application is browser-facing.
