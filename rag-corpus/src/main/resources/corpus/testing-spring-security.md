# Testing Secured Endpoints

Security is part of the behaviour of an endpoint, so tests that bypass it are testing something that
does not exist in production.

## Setup

```xml
<dependency>
  <groupId>org.springframework.security</groupId>
  <artifactId>spring-security-test</artifactId>
  <scope>test</scope>
</dependency>
```

```java
@SpringBootTest
@AutoConfigureMockMvc
class OrderControllerTest {

    @Autowired
    MockMvc mockMvc;
}
```

`@AutoConfigureMockMvc` applies the security filter chain to `MockMvc`. Without it the filters are not
in the chain and every endpoint looks public.

## Authenticating a test

```java
@Test
@WithMockUser(roles = "ADMIN")
void should_delete_order_when_user_is_admin() throws Exception {
    mockMvc.perform(delete("/orders/1").with(csrf()))
            .andExpect(status().isNoContent());
}

@Test
@WithMockUser(roles = "USER")
void should_reject_delete_when_user_is_not_admin() throws Exception {
    mockMvc.perform(delete("/orders/1").with(csrf()))
            .andExpect(status().isForbidden());
}
```

`@WithMockUser(roles = "ADMIN")` grants the authority `ROLE_ADMIN` — the prefix is added, so passing
`roles = "ROLE_ADMIN"` produces `ROLE_ROLE_ADMIN`. Use `authorities = ...` to set the exact value with
no prefix applied.

## CSRF in tests

Any state-changing request needs `.with(csrf())` or it fails with 403 — the same rule as production. A
403 in a test that expected 204 is far more often a missing CSRF token than a broken authorization
rule.

## The unauthenticated case

```java
@Test
void should_redirect_to_login_when_anonymous() throws Exception {
    mockMvc.perform(get("/dashboard"))
            .andExpect(status().is3xxRedirection());
}
```

Testing only the happy path leaves the actual security rule unverified. The denial cases are the ones
worth writing.

## Method security

`@WithMockUser` also drives `@PreAuthorize`, but only when the annotated bean is called through the
Spring context. Constructing the service with `new` bypasses the proxy and the annotation does nothing.
