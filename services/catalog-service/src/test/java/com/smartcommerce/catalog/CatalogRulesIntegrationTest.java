package com.smartcommerce.catalog;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CatalogRulesIntegrationTest extends PostgresIntegrationTest {

    @Test
    void unSkuRepetidoEnLaMismaEmpresaDa409() throws Exception {
        UUID company = UUID.randomUUID();
        String token = TestJwt.companyAdminToken(company);
        createProductOk(token, company, "DUP-1", "Original", null);

        createProduct(token, company, "DUP-1", "Repetido", null).andExpect(status().isConflict());
    }

    @Test
    void elSkuSeNormalizaAMayusculasYLaComparacionIgnoraElCaso() throws Exception {
        UUID company = UUID.randomUUID();
        String token = TestJwt.companyAdminToken(company);
        UUID id = createProductOk(token, company, "sku-lower", "Minuscula", null);

        mockMvc.perform(get("/api/companies/{c}/products/{p}", company, id)
                        .header(HttpHeaders.AUTHORIZATION, bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sku").value("SKU-LOWER"));
        createProduct(token, company, "SKU-LOWER", "Repetido", null).andExpect(status().isConflict());
    }

    @Test
    void elMismoSkuEsValidoEnEmpresasDistintas() throws Exception {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();

        createProductOk(TestJwt.companyAdminToken(a), a, "COMUN-1", "En A", null);
        createProductOk(TestJwt.companyAdminToken(b), b, "COMUN-1", "En B", null);
    }

    @Test
    void unaCategoriaRepetidaDa409PorLaRestriccionDeLaBaseDeDatos() throws Exception {
        UUID company = UUID.randomUUID();
        String token = TestJwt.companyAdminToken(company);
        createCategoryOk(token, company, "Bebidas");

        createCategory(token, company, "Bebidas").andExpect(status().isConflict());
    }

    @Test
    void elListadoDeProductosSePagina() throws Exception {
        UUID company = UUID.randomUUID();
        String token = TestJwt.companyAdminToken(company);
        for (int i = 1; i <= 3; i++) {
            createProductOk(token, company, "PAG-" + i, "Producto " + i, null);
        }

        String body = mockMvc.perform(get("/api/companies/{id}/products?size=2&page=0", company)
                        .header(HttpHeaders.AUTHORIZATION, bearer(token)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        int inPage = JsonPath.read(body, "$.content.length()");
        List<Integer> totals = JsonPath.read(body, "$..totalElements");
        assertThat(inPage).isEqualTo(2);
        assertThat(totals).containsExactly(3);
    }

    @Test
    void actualizarCambiaLosDatosPeroNoElSkuYPermiteDesactivar() throws Exception {
        UUID company = UUID.randomUUID();
        String token = TestJwt.companyAdminToken(company);
        UUID id = createProductOk(token, company, "upd-1", "Nombre original", null);

        mockMvc.perform(put("/api/companies/{c}/products/{p}", company, id)
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"IGNORADO\",\"name\":\"Nuevo nombre\",\"unit\":\"kg\",\"status\":\"INACTIVE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sku").value("UPD-1"))
                .andExpect(jsonPath("$.name").value("Nuevo nombre"))
                .andExpect(jsonPath("$.unit").value("KG"))
                .andExpect(jsonPath("$.status").value("INACTIVE"));
    }

    @Test
    void losDatosInvalidosDan400() throws Exception {
        UUID company = UUID.randomUUID();
        String token = TestJwt.companyAdminToken(company);
        String url = "/api/companies/" + company + "/products";

        postJson(token, url, "{\"sku\":\"\",\"name\":\"X\",\"unit\":\"UNIT\"}").andExpect(status().isBadRequest());
        postJson(token, url, "{\"sku\":\"OK-1\",\"name\":\"\",\"unit\":\"UNIT\"}").andExpect(status().isBadRequest());
        postJson(token, url, "{\"sku\":\"OK-1\",\"name\":\"X\"}").andExpect(status().isBadRequest());
    }
}