package com.ledgerflow.account.it;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/** CoreLedger regression through the full HTTP + security stack, plus the internal API guard. */
@AutoConfigureMockMvc
class AccountApiIT extends AbstractAccountIT {
    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper objectMapper;

    @Test
    void registerLoginDepositWithdrawAndDuplicateRequest() throws Exception {
        String token = registerAndLogin();
        long accountId = createAccount(token);

        mvc.perform(post("/api/v1/accounts/" + accountId + "/deposit").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":100.00,\"requestId\":\"dep-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.balanceAfter").value(100.00));
        mvc.perform(post("/api/v1/accounts/" + accountId + "/deposit").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":100.00,\"requestId\":\"dep-1\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(3001));
        mvc.perform(post("/api/v1/accounts/" + accountId + "/withdraw").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":150.00,\"requestId\":\"wd-1\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(2003));
        mvc.perform(get("/api/v1/accounts/" + accountId).header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.balance").value(100.00));
    }

    @Test
    void amountWithThreeDecimalsIsBadRequestNotServerError() throws Exception {
        String token = registerAndLogin();
        long accountId = createAccount(token);
        mvc.perform(post("/api/v1/accounts/" + accountId + "/deposit").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":1.005,\"requestId\":\"dep-x\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void securityBoundaries() throws Exception {
        mvc.perform(get("/api/v1/accounts")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/accounts").header("Authorization", "Bearer forged.token.value"))
                .andExpect(status().isUnauthorized());
        String token = registerAndLogin();
        mvc.perform(get("/api/v1/admin/users").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
        mvc.perform(get("/internal/v1/ledger/integrity")).andExpect(status().isUnauthorized());
        mvc.perform(get("/internal/v1/ledger/integrity").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
        mvc.perform(get("/internal/v1/ledger/integrity").header("X-Internal-Token", "integration-internal-token"))
                .andExpect(status().isOk());
    }

    private String registerAndLogin() throws Exception {
        String name = "it" + UUID.randomUUID().toString().substring(0, 10);
        mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + name + "\",\"password\":\"password123\",\"email\":\"" + name + "@example.com\"}"))
                .andExpect(status().isOk());
        String body = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + name + "\",\"password\":\"password123\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).at("/data/accessToken").asText();
    }

    private long createAccount(String token) throws Exception {
        String body = mvc.perform(post("/api/v1/accounts").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"accountName\":\"main\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode node = objectMapper.readTree(body);
        return node.at("/data/id").asLong();
    }
}
