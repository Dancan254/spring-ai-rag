# Password Storage and Encoding

Spring Security never compares passwords in plaintext. A `PasswordEncoder` hashes the submitted value
and compares it against the stored hash.

## The delegating encoder

```java
@Bean
PasswordEncoder passwordEncoder() {
    return PasswordEncoderFactories.createDelegatingPasswordEncoder();
}
```

This stores hashes with an algorithm prefix:

```
{bcrypt}$2a$10$N9qo8uLOickgx2ZMRZoMye...
{argon2}$argon2id$v=19$m=16384,t=2,p=1$...
```

The prefix is what makes migration possible. The encoder reads it to decide how to verify an existing
hash, while writing every new hash with the current default. Old passwords keep working; new ones get
the better algorithm; nobody is forced to reset anything.

Using `new BCryptPasswordEncoder()` directly gives up that property. It works, and it locks you to
bcrypt forever.

## Choosing an algorithm

bcrypt, scrypt, and argon2 are all deliberately slow, which is the point — slowness is what makes
offline brute force expensive. Argon2id is the current recommendation; bcrypt remains perfectly
acceptable and is the default.

Never use MD5, SHA-1, or SHA-256 for passwords. They are fast, and fast is the wrong property.

## Work factor

bcrypt's strength parameter defaults to 10, meaning 2^10 rounds. Raising it makes both attacks and
logins slower. Tune it so hashing takes roughly 250ms–1s on your production hardware, and revisit it as
hardware improves.

## The encoding mismatch error

```
There is no PasswordEncoder mapped for the id "null"
```

This means a stored hash has no `{id}` prefix while a delegating encoder is in use. It happens when
existing rows were written by a bare `BCryptPasswordEncoder`. Fix it by prefixing the stored values
with `{bcrypt}`, or by configuring the delegating encoder with a default for unprefixed hashes.

## Never log them

A `PasswordEncoder` protects data at rest. It does nothing about a password written to a log line or
captured in an exception message before hashing.
