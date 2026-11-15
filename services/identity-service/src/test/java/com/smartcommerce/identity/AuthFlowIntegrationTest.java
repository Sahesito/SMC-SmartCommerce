package com.smartcommerce.identity;

import com.jayway.jsonpath.JsonPath;
import com.smartcommerce.identity.access.UserAccount;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AuthFlowIntegrationTest extends PostgresIntegrationTest {

    @Test
    void elRefreshRotaYReutilizarUnTokenViejoCierraLaSesion() throws Exception {
        String first = refreshTokenOf(login(ADMIN_EMAIL, ADMIN_PASSWORD, null).andExpect(status().isOk()));

        String second = refreshTokenOf(refresh(first).andExpect(status().isOk()));
        assertThat(second).isNotEqualTo(first);

        refresh(first).andExpect(status().isUnauthorized());   // reutilización detectada
        refresh(second).andExpect(status().isUnauthorized());  // la sesión nueva también se cerró
    }

    @Test
    void despuesDelLogoutElRefreshTokenYaNoSirve() throws Exception {
        String refreshToken = refreshTokenOf(login(ADMIN_EMAIL, ADMIN_PASSWORD, null).andExpect(status().isOk()));

        mockMvc.perform(post("/api/auth/logout").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"%s\"}".formatted(refreshToken)))
                .andExpect(status().isNoContent());

        refresh(refreshToken).andExpect(status().isUnauthorized());
    }

    @Test
    void cincoFallosBloqueanLaCuentaAunConLaClaveCorrecta() throws Exception {
        UUID company = createCompany(platformToken(), "Bloqueo " + unique(), "TL" + unique());
        String email = "bloqueo-" + unique() + "@test.local";
        createMember(email, "CASHIER", company);

        for (int i = 0; i < 5; i++) {
            login(email, "incorrecta1234", null).andExpect(status().isUnauthorized());
        }
        login(email, MEMBER_PASSWORD, null).andExpect(status().isUnauthorized());
    }

    @Test
    void unUsuarioDeVariasEmpresasDebeElegirCuando() throws Exception {
        String token = platformToken();
        UUID a = createCompany(token, "Multi A " + unique(), "TM" + unique());
        UUID b = createCompany(token, "Multi B " + unique(), "TN" + unique());
        String email = "multi-" + unique() + "@test.local";
        UserAccount user = createUser(email);
        addMembership(user, "CASHIER", a);
        addMembership(user, "STORE_MANAGER", b);

        login(email, MEMBER_PASSWORD, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.companies.length()").value(2));
        login(email, MEMBER_PASSWORD, a).andExpect(status().isOk());
    }

    private ResultActions refresh(String refreshToken) throws Exception {
        return mockMvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\":\"%s\"}".formatted(refreshToken)));
    }

    private String refreshTokenOf(ResultActions result) throws Exception {
        String body = result.andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.refreshToken");
    }
}