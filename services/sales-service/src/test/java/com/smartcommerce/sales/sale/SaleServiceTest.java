package com.smartcommerce.sales.sale;

import com.smartcommerce.platform.security.ApiException;
import com.smartcommerce.platform.security.Caller;
import com.smartcommerce.sales.inventory.InventoryClient;
import com.smartcommerce.sales.inventory.InventoryClient.IssueOutcome;
import com.smartcommerce.sales.price.PriceRepository;
import com.smartcommerce.sales.reference.ReferenceChecker;
import com.smartcommerce.sales.sale.SaleRepository.LineRow;
import com.smartcommerce.sales.sale.SaleRepository.SaleRow;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SaleServiceTest {

    private static final UUID P1 = new UUID(0, 1);
    private static final UUID P2 = new UUID(0, 2);

    private final SaleRepository sales = mock(SaleRepository.class);
    private final PriceRepository prices = mock(PriceRepository.class);
    private final ReferenceChecker references = mock(ReferenceChecker.class);
    private final InventoryClient inventory = mock(InventoryClient.class);
    private final TransactionTemplate tx = new TransactionTemplate(mock(PlatformTransactionManager.class));
    private final SaleService service = new SaleService(sales, prices, references, inventory, tx);

    private final UUID company = UUID.randomUUID();
    private final UUID branch = UUID.randomUUID();
    private final Caller cashier = new Caller(UUID.randomUUID(), company, false, Set.of("CASHIER"));

    private SaleRequest request(SaleLineRequest... lines) {
        return new SaleRequest(branch, List.of(lines));
    }

    private static SaleLineRequest line(UUID product, String quantity) {
        return new SaleLineRequest(product, new BigDecimal(quantity));
    }

    private SaleRow saleRow(UUID id, String status, String total, String key) {
        return new SaleRow(id, company, branch, status, new BigDecimal(total), key, null,
                UUID.randomUUID(), OffsetDateTime.now());
    }

    private static LineRow lineRow(UUID product, String quantity, String price, String total) {
        return new LineRow(product, new BigDecimal(quantity), new BigDecimal(price), new BigDecimal(total));
    }

    private static void assertStatus(Throwable error, HttpStatus expected) {
        assertThat(error).isInstanceOfSatisfying(ApiException.class,
                ex -> assertThat(ex.getStatus()).isEqualTo(expected));
    }

    /** Prepara una venta nueva de 2 unidades de P1 a 5.00 que queda registrada como PENDING. */
    private UUID newPendingSale() {
        UUID saleId = UUID.randomUUID();
        when(sales.findByClientKey(company, "k1")).thenReturn(Optional.empty());
        when(prices.findPrices(eq(company), any())).thenReturn(Map.of(P1, new BigDecimal("5.00")));
        when(sales.insertSale(any(), any(), any(), any(), any())).thenReturn(saleRow(saleId, "PENDING", "10.00", "k1"));
        when(sales.findLines(saleId)).thenReturn(List.of(lineRow(P1, "2", "5.00", "10.00")));
        return saleId;
    }

    @Test
    void unaVentaEnOtraEmpresaDa404YNoTocaNada() {
        UUID other = UUID.randomUUID();
        Caller stranger = new Caller(UUID.randomUUID(), other, false, Set.of("CASHIER"));

        assertThatThrownBy(() -> service.create(stranger, company, "k1", request(line(P1, "1"))))
                .satisfies(ex -> assertStatus(ex, HttpStatus.NOT_FOUND));
        verifyNoInteractions(sales, prices, references, inventory);
    }

    @Test
    void unAuditorNoPuedeRegistrarVentas() {
        Caller auditor = new Caller(UUID.randomUUID(), company, false, Set.of("AUDITOR"));

        assertThatThrownBy(() -> service.create(auditor, company, "k1", request(line(P1, "1"))))
                .satisfies(ex -> assertStatus(ex, HttpStatus.FORBIDDEN));
        verifyNoInteractions(sales, prices, references, inventory);
    }

    @Test
    void laClaveDeIdempotenciaEsObligatoria() {
        assertThatThrownBy(() -> service.create(cashier, company, "  ", request(line(P1, "1"))))
                .satisfies(ex -> assertStatus(ex, HttpStatus.BAD_REQUEST));
        verifyNoInteractions(sales, prices, references, inventory);
    }

    @Test
    void unProductoSinPrecioDa409YNoRegistraLaVenta() {
        when(sales.findByClientKey(company, "k1")).thenReturn(Optional.empty());
        when(prices.findPrices(eq(company), any())).thenReturn(Map.of(P1, new BigDecimal("5.00")));

        assertThatThrownBy(() -> service.create(cashier, company, "k1", request(line(P1, "1"), line(P2, "1"))))
                .satisfies(ex -> assertStatus(ex, HttpStatus.CONFLICT));
        verify(sales, never()).insertSale(any(), any(), any(), any(), any());
        verifyNoInteractions(inventory);
    }

    @Test
    void elTotalSumaLasLineasRedondeadasADosDecimales() {
        when(sales.findByClientKey(company, "k1")).thenReturn(Optional.empty());
        when(prices.findPrices(eq(company), any()))
                .thenReturn(Map.of(P1, new BigDecimal("1.00"), P2, new BigDecimal("3.50")));
        UUID saleId = UUID.randomUUID();
        when(sales.insertSale(any(), any(), any(), any(), any())).thenReturn(saleRow(saleId, "PENDING", "7.51", "k1"));
        when(sales.findById(company, saleId)).thenReturn(Optional.of(saleRow(saleId, "PENDING", "7.51", "k1")));
        when(inventory.issue(any(), any(), any(), any(), any())).thenReturn(IssueOutcome.unavailable());

        // 0.505 x 1.00 = 0.505 -> 0.51 (HALF_UP); 2 x 3.50 = 7.00; total 7.51
        service.create(cashier, company, "k1", request(line(P1, "0.505"), line(P2, "2")));

        verify(sales).insertSale(eq(company), eq(branch), eq(new BigDecimal("7.51")), eq("k1"), eq(cashier.userId()));
        verify(sales).insertLine(saleId, P1, new BigDecimal("0.505"), new BigDecimal("1.00"), new BigDecimal("0.51"));
        verify(sales).insertLine(saleId, P2, new BigDecimal("2"), new BigDecimal("3.50"), new BigDecimal("7.00"));
    }

    @Test
    void siInventarioAplicaLaSalidaLaVentaQuedaConfirmada() {
        UUID saleId = newPendingSale();
        when(inventory.issue(eq(company), eq(branch), eq("sale-" + saleId), any(), any()))
                .thenReturn(IssueOutcome.applied());
        when(sales.findById(company, saleId)).thenReturn(Optional.of(saleRow(saleId, "CONFIRMED", "10.00", "k1")));

        SaleResult result = service.create(cashier, company, "k1", request(line(P1, "2")));

        assertThat(result.created()).isTrue();
        assertThat(result.sale().status()).isEqualTo(SaleStatus.CONFIRMED);
        verify(sales).markConfirmed(company, saleId);
    }

    @Test
    void siInventarioRechazaPorStockLaVentaQuedaRechazadaConSuMotivo() {
        UUID saleId = newPendingSale();
        String reason = "Stock insuficiente para el producto " + P1;
        when(inventory.issue(any(), any(), any(), any(), any())).thenReturn(IssueOutcome.rejected(reason));
        when(sales.findById(company, saleId)).thenReturn(Optional.of(new SaleRow(saleId, company, branch,
                "REJECTED", new BigDecimal("10.00"), "k1", reason, UUID.randomUUID(), OffsetDateTime.now())));

        SaleResult result = service.create(cashier, company, "k1", request(line(P1, "2")));

        assertThat(result.sale().status()).isEqualTo(SaleStatus.REJECTED);
        assertThat(result.sale().rejectionReason()).isEqualTo(reason);
        verify(sales).markRejected(company, saleId, reason);
        verify(sales, never()).markConfirmed(any(), any());
    }

    @Test
    void siInventarioNoRespondeLaVentaQuedaPendienteParaReintentar() {
        UUID saleId = newPendingSale();
        when(inventory.issue(any(), any(), any(), any(), any())).thenReturn(IssueOutcome.unavailable());
        when(sales.findById(company, saleId)).thenReturn(Optional.of(saleRow(saleId, "PENDING", "10.00", "k1")));

        SaleResult result = service.create(cashier, company, "k1", request(line(P1, "2")));

        assertThat(result.sale().status()).isEqualTo(SaleStatus.PENDING);
        verify(sales, never()).markConfirmed(any(), any());
        verify(sales, never()).markRejected(any(), any(), any());
    }

    @Test
    void elReintentoDeUnaVentaConfirmadaLaDevuelveSinTocarInventario() {
        UUID saleId = UUID.randomUUID();
        when(sales.findByClientKey(company, "k1")).thenReturn(Optional.of(saleRow(saleId, "CONFIRMED", "10.00", "k1")));
        when(sales.findLines(saleId)).thenReturn(List.of(lineRow(P1, "2", "5.00", "10.00")));

        SaleResult result = service.create(cashier, company, "k1", request(line(P1, "2")));

        assertThat(result.created()).isFalse();
        assertThat(result.sale().status()).isEqualTo(SaleStatus.CONFIRMED);
        verify(sales, never()).insertSale(any(), any(), any(), any(), any());
        verifyNoInteractions(inventory, references);
    }

    @Test
    void elReintentoDeUnaVentaPendienteVuelveAPedirElDescuentoYLaConfirma() {
        UUID saleId = UUID.randomUUID();
        when(sales.findByClientKey(company, "k1")).thenReturn(Optional.of(saleRow(saleId, "PENDING", "10.00", "k1")));
        when(sales.findLines(saleId)).thenReturn(List.of(lineRow(P1, "2", "5.00", "10.00")));
        when(inventory.issue(eq(company), eq(branch), eq("sale-" + saleId), any(), any()))
                .thenReturn(IssueOutcome.applied());
        when(sales.findById(company, saleId)).thenReturn(Optional.of(saleRow(saleId, "CONFIRMED", "10.00", "k1")));

        SaleResult result = service.create(cashier, company, "k1", request(line(P1, "2")));

        assertThat(result.created()).isFalse();
        assertThat(result.sale().status()).isEqualTo(SaleStatus.CONFIRMED);
        verify(sales).markConfirmed(company, saleId);
        verify(sales, never()).insertSale(any(), any(), any(), any(), any());
    }

    @Test
    void laMismaClaveConOtrasLineasDa409() {
        UUID saleId = UUID.randomUUID();
        when(sales.findByClientKey(company, "k1")).thenReturn(Optional.of(saleRow(saleId, "CONFIRMED", "10.00", "k1")));
        when(sales.findLines(saleId)).thenReturn(List.of(lineRow(P1, "2", "5.00", "10.00")));

        assertThatThrownBy(() -> service.create(cashier, company, "k1", request(line(P1, "3"))))
                .satisfies(ex -> assertStatus(ex, HttpStatus.CONFLICT));
        verifyNoInteractions(inventory);
    }

    @Test
    void siOtraPeticionRegistroLaMismaClaveAntesSeRetomaSuVenta() {
        UUID winnerId = UUID.randomUUID();
        SaleRow winner = saleRow(winnerId, "CONFIRMED", "10.00", "k1");
        when(sales.findByClientKey(company, "k1")).thenReturn(Optional.empty(), Optional.of(winner));
        when(prices.findPrices(eq(company), any())).thenReturn(Map.of(P1, new BigDecimal("5.00")));
        when(sales.insertSale(any(), any(), any(), any(), any())).thenThrow(new DuplicateKeyException("clave repetida"));
        when(sales.findLines(winnerId)).thenReturn(List.of(lineRow(P1, "2", "5.00", "10.00")));

        SaleResult result = service.create(cashier, company, "k1", request(line(P1, "2")));

        assertThat(result.created()).isFalse();
        assertThat(result.sale().id()).isEqualTo(winnerId);
        verifyNoInteractions(inventory);
    }

    private final Caller manager = new Caller(UUID.randomUUID(), company, false, Set.of("STORE_MANAGER"));

    @Test
    void unCajeroNoPuedeAnularVentas() {
        assertThatThrownBy(() -> service.voidSale(cashier, company, UUID.randomUUID(), "x"))
                .satisfies(ex -> assertStatus(ex, HttpStatus.FORBIDDEN));
        verifyNoInteractions(sales, inventory);
    }

    @Test
    void anularUnaVentaConfirmadaDevuelveElStockYLaDejaAnulada() {
        UUID saleId = UUID.randomUUID();
        when(sales.findById(company, saleId)).thenReturn(
                Optional.of(saleRow(saleId, "CONFIRMED", "10.00", "k1")),
                Optional.of(saleRow(saleId, "VOIDED", "10.00", "k1")));
        when(sales.findLines(saleId)).thenReturn(List.of(lineRow(P1, "2", "5.00", "10.00")));
        when(inventory.returnStock(eq(company), eq(branch), eq("void-" + saleId), any(), any()))
                .thenReturn(IssueOutcome.applied());

        SaleResult result = service.voidSale(manager, company, saleId, "error de digitación");

        assertThat(result.sale().status()).isEqualTo(SaleStatus.VOIDED);
        verify(sales).markVoidPending(company, saleId, "error de digitación", manager.userId());
        verify(sales).markVoided(company, saleId);
    }

    @Test
    void siInventarioNoRespondeLaAnulacionQuedaPendienteParaReintentar() {
        UUID saleId = UUID.randomUUID();
        when(sales.findById(company, saleId)).thenReturn(
                Optional.of(saleRow(saleId, "CONFIRMED", "10.00", "k1")),
                Optional.of(saleRow(saleId, "VOID_PENDING", "10.00", "k1")));
        when(sales.findLines(saleId)).thenReturn(List.of(lineRow(P1, "2", "5.00", "10.00")));
        when(inventory.returnStock(any(), any(), any(), any(), any())).thenReturn(IssueOutcome.unavailable());

        SaleResult result = service.voidSale(manager, company, saleId, null);

        assertThat(result.sale().status()).isEqualTo(SaleStatus.VOID_PENDING);
        verify(sales, never()).markVoided(any(), any());
        verify(sales, never()).revertVoid(any(), any());
    }

    @Test
    void siInventarioRechazaLaDevolucionLaVentaVuelveAConfirmadaYDa409() {
        UUID saleId = UUID.randomUUID();
        when(sales.findById(company, saleId)).thenReturn(Optional.of(saleRow(saleId, "CONFIRMED", "10.00", "k1")));
        when(sales.findLines(saleId)).thenReturn(List.of(lineRow(P1, "2", "5.00", "10.00")));
        when(inventory.returnStock(any(), any(), any(), any(), any())).thenReturn(IssueOutcome.rejected("sin permiso"));

        assertThatThrownBy(() -> service.voidSale(manager, company, saleId, null))
                .satisfies(ex -> assertStatus(ex, HttpStatus.CONFLICT));
        verify(sales).revertVoid(company, saleId);
        verify(sales, never()).markVoided(any(), any());
    }

    @Test
    void anularUnaVentaYaAnuladaLaDevuelveSinTocarInventario() {
        UUID saleId = UUID.randomUUID();
        when(sales.findById(company, saleId)).thenReturn(Optional.of(saleRow(saleId, "VOIDED", "10.00", "k1")));
        when(sales.findLines(saleId)).thenReturn(List.of(lineRow(P1, "2", "5.00", "10.00")));

        SaleResult result = service.voidSale(manager, company, saleId, null);

        assertThat(result.sale().status()).isEqualTo(SaleStatus.VOIDED);
        verifyNoInteractions(inventory);
        verify(sales, never()).markVoidPending(any(), any(), any(), any());
    }

    @Test
    void soloSePuedeAnularUnaVentaConfirmada() {
        UUID saleId = UUID.randomUUID();
        when(sales.findById(company, saleId)).thenReturn(Optional.of(saleRow(saleId, "PENDING", "10.00", "k1")));
        assertThatThrownBy(() -> service.voidSale(manager, company, saleId, null))
                .satisfies(ex -> assertStatus(ex, HttpStatus.CONFLICT));

        when(sales.findById(company, saleId)).thenReturn(Optional.of(saleRow(saleId, "REJECTED", "10.00", "k1")));
        assertThatThrownBy(() -> service.voidSale(manager, company, saleId, null))
                .satisfies(ex -> assertStatus(ex, HttpStatus.CONFLICT));

        verifyNoInteractions(inventory);
    }

    @Test
    void unaAnulacionPendienteSeReintentaConLaMismaClaveYSeCompleta() {
        UUID saleId = UUID.randomUUID();
        when(sales.findById(company, saleId)).thenReturn(
                Optional.of(saleRow(saleId, "VOID_PENDING", "10.00", "k1")),
                Optional.of(saleRow(saleId, "VOIDED", "10.00", "k1")));
        when(sales.findLines(saleId)).thenReturn(List.of(lineRow(P1, "2", "5.00", "10.00")));
        when(inventory.returnStock(eq(company), eq(branch), eq("void-" + saleId), any(), any()))
                .thenReturn(IssueOutcome.applied());

        SaleResult result = service.voidSale(manager, company, saleId, null);

        assertThat(result.sale().status()).isEqualTo(SaleStatus.VOIDED);
        verify(sales).markVoided(company, saleId);
        verify(sales, never()).markVoidPending(any(), any(), any(), any());
    }
}