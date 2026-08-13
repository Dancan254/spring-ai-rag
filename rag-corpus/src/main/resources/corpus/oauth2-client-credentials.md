# The Client Credentials Grant

Client credentials is the OAuth2 flow for machine-to-machine calls. There is no user, no browser, and
no redirect — the application authenticates as itself and receives a token for its own identity.

## Registering the client

```yaml
spring:
  security:
    oauth2:
      client:
        registration:
          inventory-api:
            client-id: ${INVENTORY_CLIENT_ID}
            client-secret: ${INVENTORY_CLIENT_SECRET}
            authorization-grant-type: client_credentials
            scope: inventory:read
        provider:
          inventory-api:
            token-uri: https://auth.example.com/oauth2/token
```

The `authorization-grant-type` is what separates this from a login registration. An `oauth2Login()`
registration uses `authorization_code` and involves a user; this one never does.

## Getting a token

```java
@Bean
OAuth2AuthorizedClientManager authorizedClientManager(
        ClientRegistrationRepository registrations,
        OAuth2AuthorizedClientRepository authorizedClients) {

    var provider = OAuth2AuthorizedClientProviderBuilder.builder()
            .clientCredentials()
            .build();

    var manager = new DefaultOAuth2AuthorizedClientManager(registrations, authorizedClients);
    manager.setAuthorizedClientProvider(provider);
    return manager;
}
```

## Calling with it

```java
@Bean
RestClient inventoryRestClient(OAuth2AuthorizedClientManager manager) {
    var interceptor = new OAuth2ClientHttpRequestInterceptor(manager);
    interceptor.setClientRegistrationIdResolver(request -> "inventory-api");

    return RestClient.builder()
            .baseUrl("https://inventory.example.com")
            .requestInterceptor(interceptor)
            .build();
}
```

The interceptor acquires a token, caches it, attaches it as a bearer header, and refreshes it before
expiry. Fetching a token by hand on every call is the common mistake — it works, and it makes a token
request per business request.

## No refresh token

Client credentials grants do not issue refresh tokens. There is no need: the client can always
re-authenticate with its own secret. An authorization server issuing one here is misconfigured.

## Scopes are the authorization

With no user there are no user roles. The token's scopes are the entire basis for what the caller may
do, so they should be narrow and per-integration rather than one shared client with everything.
