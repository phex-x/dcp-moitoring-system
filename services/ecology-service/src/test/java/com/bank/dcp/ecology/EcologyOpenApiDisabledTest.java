package com.bank.dcp.ecology;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "API_DOCS_ENABLED=false")
class EcologyOpenApiDisabledTest extends AbstractEcologyIntegrationTest {
    @Test
    void disablingDocumentationBlocksAnonymousAndSignedInUsersIncludingVersionedAssets() throws Exception {
        for (String path : List.of("/swagger-ui.html", "/swagger-ui/index.html", "/swagger-ui/swagger-ui-bundle.js",
                "/webjars/swagger-ui/index.html", "/webjars/swagger-ui/swagger-ui.css",
                "/webjars/swagger-ui/5.32.14/swagger-ui-bundle.js", "/v3/api-docs", "/v3/api-docs.yaml",
                "/v3/api-docs/swagger-config")) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
            mvc.perform(get(path).header("Authorization", "Bearer " + token("ADMIN")))
                    .andExpect(status().isForbidden());
        }
    }
}
