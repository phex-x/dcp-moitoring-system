package com.bank.dcp.ecology.config;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;
import com.fasterxml.jackson.databind.type.LogicalType;
import java.io.IOException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import org.springframework.boot.jackson2.autoconfigure.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Не позволяет JSON-запросам незаметно менять типы значений из REST-контракта. */
@Configuration(proxyBeanMethods = false)
public class CatalogJsonConfiguration {
    @Bean
    Jackson2ObjectMapperBuilderCustomizer catalogJsonTypes() {
        return builder -> {
            builder.deserializerByType(Instant.class, new IsoInstantDeserializer());
            builder.postConfigurer(mapper -> mapper.coercionConfigFor(LogicalType.Textual)
                    .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail));
        };
    }

    private static final class IsoInstantDeserializer extends StdDeserializer<Instant> {
        private IsoInstantDeserializer() { super(Instant.class); }

        @Override
        public Instant deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.hasToken(JsonToken.VALUE_STRING)) {
                return context.reportInputMismatch(Instant.class, "Ожидается строка ISO-8601 с часовым поясом");
            }
            try {
                return Instant.parse(parser.getText());
            } catch (DateTimeParseException exception) {
                return context.reportInputMismatch(Instant.class, "Ожидается строка ISO-8601 с часовым поясом");
            }
        }
    }
}
