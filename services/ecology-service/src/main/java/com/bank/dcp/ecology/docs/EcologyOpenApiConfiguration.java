package com.bank.dcp.ecology.docs;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class EcologyOpenApiConfiguration {
    @Bean
    OpenAPI ecologyOpenApi() {
        return new OpenAPI().info(new Info().title("DCP Ecology API").version("v1")
                .description("Каркас сервиса экологического анализа. Бизнес API пока не реализован; "
                        + "каталог оборудования и экологические расчёты будут добавлены отдельно."))
                .paths(new Paths()).components(new Components());
    }
}
