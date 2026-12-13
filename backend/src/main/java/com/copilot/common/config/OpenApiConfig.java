package com.copilot.common.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI copilotOpenApi(@Value("${copilot.version:0.1.0-SNAPSHOT}") String version) {
        return new OpenAPI()
                .info(new Info()
                        .title("DevOps AI Co-Pilot Control Plane API")
                        .version(version)
                        .description("Deterministic CI/CD, deployment, observability, and AI investigation control plane API.")
                        .license(new License().name("MIT")));
    }
}
