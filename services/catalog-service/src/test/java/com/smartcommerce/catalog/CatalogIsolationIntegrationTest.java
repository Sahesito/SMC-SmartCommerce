package com.smartcommerce.catalog;

import com.smartcommerce.catalog.category.Category;
import com.smartcommerce.catalog.category.CategoryRepository;
import com.smartcommerce.catalog.product.ProductRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CatalogIsolationIntegrationTest extends PostgresIntegrationTest {

    @Autowired
    private ProductRepository products;
    @Autowired
    private CategoryRepository categories;

    private final UUID companyA = UUID.randomUUID();
    private final UUID companyB = UUID.randomUUID();
    private String tokenAdminA;
    private String tokenAdminB;
    private String tokenCashierA;
    private UUID catB;
    private UUID prodA;
    private UUID prodB;

    @BeforeAll
    void setUp() throws Exception {
        tokenAdminA = TestJwt.companyAdminToken(companyA);
        tokenAdminB = TestJwt.companyAdminToken(companyB);
        tokenCashierA = TestJwt.cashierToken(companyA);
        UUID catA = createCategoryOk(tokenAdminA, companyA, "Categoria A");
        catB = createCategoryOk(tokenAdminB, companyB, "Categoria B");
        prodA = createProductOk(tokenAdminA, companyA, "SKU-A1", "Producto A1", catA);
        prodB = createProductOk(tokenAdminB, companyB, "SKU-B1", "Producto B1", catB);
    }

    @Test
    void sinTokenDa401() throws Exception {
        mockMvc.perform(get("/api/companies/{id}/products", companyA)).andExpect(status().isUnauthorized());
    }

    @Test
    void unTokenFirmadoConOtraClaveDa401() throws Exception {
        mockMvc.perform(get("/api/companies/{id}/products", companyA)
                        .header(HttpHeaders.AUTHORIZATION, bearer(TestJwt.forgedAdminToken(companyA))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void losProductosDeOtraEmpresaSeResponden404() throws Exception {
        mockMvc.perform(get("/api/companies/{id}/products", companyB)
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenAdminA)))
                .andExpect(status().isNotFound());
    }

    @Test
    void lasCategoriasDeOtraEmpresaSeResponden404() throws Exception {
        mockMvc.perform(get("/api/companies/{id}/categories", companyB)
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenAdminA)))
                .andExpect(status().isNotFound());
    }

    @Test
    void noSePuedeCrearUnaCategoriaEnOtraEmpresa() throws Exception {
        createCategory(tokenAdminA, companyB, "Intrusa").andExpect(status().isNotFound());

        assertThat(categories.findByCompanyId(companyB)).extracting(Category::getName)
                .containsExactly("Categoria B");
    }

    @Test
    void noSePuedeCrearUnProductoEnOtraEmpresa() throws Exception {
        createProduct(tokenAdminA, companyB, "SKU-INTRUSO", "Intruso", null).andExpect(status().isNotFound());

        assertThat(products.existsByCompanyIdAndSku(companyB, "SKU-INTRUSO")).isFalse();
    }

    @Test
    void noSePuedeAsignarUnaCategoriaDeOtraEmpresa() throws Exception {
        createProduct(tokenAdminA, companyA, "SKU-CAT-AJENA", "Producto", catB)
                .andExpect(status().isNotFound());

        assertThat(products.existsByCompanyIdAndSku(companyA, "SKU-CAT-AJENA")).isFalse();
    }

    @Test
    void noSePuedeUsarUnaCategoriaPadreDeOtraEmpresa() throws Exception {
        postJson(tokenAdminA, "/api/companies/" + companyA + "/categories",
                "{\"name\":\"Hija\",\"parentId\":\"" + catB + "\"}")
                .andExpect(status().isNotFound());

        assertThat(categories.findByCompanyId(companyA)).extracting(Category::getName)
                .doesNotContain("Hija");
    }

    @Test
    void noSePuedeModificarUnProductoDeOtraEmpresaPorNingunaRuta() throws Exception {
        String update = "{\"sku\":\"SKU-A1\",\"name\":\"Hackeado\",\"unit\":\"UNIT\"}";

        mockMvc.perform(put("/api/companies/{c}/products/{p}", companyB, prodA)
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenAdminB))
                        .contentType(MediaType.APPLICATION_JSON).content(update))
                .andExpect(status().isNotFound());
        mockMvc.perform(put("/api/companies/{c}/products/{p}", companyA, prodA)
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenAdminB))
                        .contentType(MediaType.APPLICATION_JSON).content(update))
                .andExpect(status().isNotFound());

        assertThat(products.findByIdAndCompanyId(prodA, companyA).orElseThrow().getName())
                .isEqualTo("Producto A1");
    }

    @Test
    void unProductoAjenoNoSeAlcanzaPorId() throws Exception {
        mockMvc.perform(get("/api/companies/{c}/products/{p}", companyA, prodB)
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenAdminA)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/companies/{c}/products/{p}", companyB, prodB)
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenAdminA)))
                .andExpect(status().isNotFound());
    }

    @Test
    void unCajeroLeePeroNoEscribe() throws Exception {
        mockMvc.perform(get("/api/companies/{id}/products", companyA)
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenCashierA)))
                .andExpect(status().isOk());
        createProduct(tokenCashierA, companyA, "SKU-CAJERO", "Producto", null)
                .andExpect(status().isForbidden());
        createCategory(tokenCashierA, companyA, "Cajero").andExpect(status().isForbidden());

        assertThat(products.existsByCompanyIdAndSku(companyA, "SKU-CAJERO")).isFalse();
    }

    @Test
    void elAdministradorDePlataformaVeTodasLasEmpresas() throws Exception {
        String platform = TestJwt.platformAdminToken();

        mockMvc.perform(get("/api/companies/{id}/products", companyA)
                        .header(HttpHeaders.AUTHORIZATION, bearer(platform)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/companies/{id}/products", companyB)
                        .header(HttpHeaders.AUTHORIZATION, bearer(platform)))
                .andExpect(status().isOk());
    }
}