package com.devanshedutech.config;

import tools.jackson.core.StreamReadConstraints;
import org.springframework.boot.jackson.autoconfigure.JsonFactoryBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class JacksonConfig {
    @Bean
    public JsonFactoryBuilderCustomizer jsonCustomizer() {
        return builder -> builder.streamReadConstraints(StreamReadConstraints.builder()
                .maxStringLength(50_000_000).build());
    }
}
