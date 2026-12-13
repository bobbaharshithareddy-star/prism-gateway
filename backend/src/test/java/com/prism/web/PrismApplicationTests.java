package com.prism.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/** Boots the full Spring context on an in-memory H2 database (no providers needed). */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:prismtest;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE")
@AutoConfigureMockMvc
class PrismApplicationTests {

    @Autowired
    private MockMvc mvc;

    @Test
    void invalidKeyIsRejectedWithHeaderContract() throws Exception {
        mvc.perform(post("/v1/chat/completions").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer not-a-key")
                        .content("{\"model\":\"fast\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("x-prism-cache", "miss"))
                .andExpect(jsonPath("$.error.type").value("authentication_error"));
    }

    @Test
    void adminRequiresToken() throws Exception {
        mvc.perform(get("/admin/keys")).andExpect(status().isUnauthorized());
        mvc.perform(get("/admin/keys").header("X-Admin-Token", "prism-admin-demo"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(4));
    }

    @Test
    void routingEvalEndpointReportsAccuracy() throws Exception {
        mvc.perform(get("/admin/routing/eval").header("X-Admin-Token", "prism-admin-demo"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(20));
    }
}
