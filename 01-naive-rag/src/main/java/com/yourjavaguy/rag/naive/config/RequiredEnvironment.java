package com.yourjavaguy.rag.naive.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.boot.context.logging.LoggingApplicationListener;
import org.springframework.context.ApplicationListener;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Fires once property sources are loaded but before any bean is created — the point where a missing
 * endpoint would otherwise surface as "URISyntaxException: Illegal character in path at index 1".
 * Checks the resolved property, so it does not care whether the value came from the environment,
 * application.yml, or a command-line argument.
 */
public class RequiredEnvironment implements ApplicationListener<ApplicationEnvironmentPreparedEvent>, Ordered {

    private static final Logger log = LoggerFactory.getLogger(RequiredEnvironment.class);

    private static final Map<String, String> REQUIRED = new LinkedHashMap<>();

    static {
        REQUIRED.put("spring.ai.openai.api-key", "AZURE_OPENAI_API_KEY");
        REQUIRED.put("spring.ai.openai.base-url", "AZURE_OPENAI_ENDPOINT");
    }

    /** After {@link LoggingApplicationListener}, otherwise logging is not configured yet. */
    @Override
    public int getOrder() {
        return LoggingApplicationListener.DEFAULT_ORDER + 1;
    }

    @Override
    public void onApplicationEvent(ApplicationEnvironmentPreparedEvent event) {
        ConfigurableEnvironment environment = event.getEnvironment();

        List<String> missing = REQUIRED.entrySet().stream()
                .filter(entry -> !isResolved(environment, entry.getKey()))
                .map(entry -> entry.getKey() + "   (set " + entry.getValue() + ")")
                .toList();

        if (missing.isEmpty()) {
            return;
        }

        log.error("""

                Cannot start: Azure OpenAI is not configured.

                  missing:  {}

                Set them and try again:

                  export AZURE_OPENAI_API_KEY=<your-key>
                  export AZURE_OPENAI_ENDPOINT=https://<your-resource>.cognitiveservices.azure.com/

                Optional — these fall back to the values in application.yml:

                  export AZURE_OPENAI_CHAT_DEPLOYMENT=<your-chat-deployment>
                  export AZURE_OPENAI_EMBEDDING_DEPLOYMENT=<your-embedding-deployment>
                """, String.join("\n  missing:  ", missing));

        System.exit(1);
    }

    // An unresolvable ${...} placeholder throws rather than returning null, and counts as missing.
    private static boolean isResolved(ConfigurableEnvironment environment, String property) {
        try {
            String value = environment.getProperty(property);
            return value != null && !value.isBlank();
        }
        catch (IllegalArgumentException unresolvablePlaceholder) {
            return false;
        }
    }
}
