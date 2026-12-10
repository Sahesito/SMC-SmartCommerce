package com.smartcommerce.inventory.stock;

import com.smartcommerce.inventory.reference.ReferenceChecker;
import com.smartcommerce.inventory.stock.StockRepository.MovementRow;
import com.smartcommerce.platform.security.ApiException;
import com.smartcommerce.platform.security.Caller;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import org.mockito.InOrder;
import static org.mockito.Mockito.inOrder;

class InventoryServiceTest {

    private final StockRepository stock = mock(StockRepository.class);
    private final ReferenceChecker references = mock(ReferenceChecker.class);
    private final TransactionTemplate tx = new TransactionTemplate(mock(PlatformTransactionManager.class));
    private final InventoryService service = new InventoryService(stock, references, tx);

    private final UUID company = UUID.randomUUID();
    private final UUID branch = UUID.randomUUID();
    private final UUID product = UUID.randomUUID();


    private static final UUID FIRST_PRODUCT = new UUID(0, 1);
    private static final UUID SECOND_PRODUCT = new UUID(0, 2);

    private IssueRequest issueOf(IssueLine... lines) {
        return new IssueRequest(branch, null, List.of(lines));
    }

    private static IssueLine lineOf(UUID productId, String quantity) {
        return new IssueLine(productId, new BigDecimal(quantity));
    }

    @Test
    void siLaMismaClaveGanoMientrasFaltabaStockSeDevuelveSuResultadoEnVezDeUn409() {
        MovementRow winner = row("ISSUE", "-5", "0", "k");
        when(stock.findByIdempotencyKey(company, "k")).thenReturn(Optional.empty(), Optional.of(winner));
        when(references.productStatus(company, product)).thenReturn("ACTIVE");
        when(stock.decrease(company, branch, product, new BigDecimal("5"))).thenReturn(Optional.empty());

        MovementResult result = service.record(keeperOf(company), company, "k", request(MovementType.ISSUE, "5"));

        assertThat(result.created()).isFalse();
        assertThat(result.movement().id()).isEqualTo(winner.id());
    }

    @Test
    void unaSalidaMultipleEnOtraEmpresaDa404YNoTocaNada() {
        UUID other = UUID.randomUUID();

        assertThatThrownBy(() -> service.issue(keeperOf(other), company, "v1", issueOf(lineOf(product, "1"))))
                .satisfies(ex -> assertStatus(ex, HttpStatus.NOT_FOUND));
        verifyNoInteractions(stock, references);
    }

    @Test
    void unAuditorNoPuedeRegistrarSalidasMultiples() {
        Caller auditor = new Caller(UUID.randomUUID(), company, false, Set.of("AUDITOR"));

        assertThatThrownBy(() -> service.issue(auditor, company, "v1", issueOf(lineOf(product, "1"))))
                .satisfies(ex -> assertStatus(ex, HttpStatus.FORBIDDEN));
        verifyNoInteractions(stock, references);
    }
    
    @Test
    void laClaveDeUnaSalidaMultipleAdmiteComoMaximo60Caracteres() {
        String tooLong = "x".repeat(61);

        assertThatThrownBy(() -> service.issue(keeperOf(company), company, tooLong, issueOf(lineOf(product, "1"))))
                .satisfies(ex -> assertStatus(ex, HttpStatus.BAD_REQUEST));
        verifyNoInteractions(stock, references);
    }

    @Test
    void lasLineasRepetidasSeSumanYSeProcesanOrdenadasPorProducto() {
        when(references.productStatus(any(), any())).thenReturn("ACTIVE");
        when(stock.decrease(eq(company), eq(branch), any(), any())).thenReturn(Optional.of(new BigDecimal("5")));
        when(stock.insertMovementInBatch(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(row("ISSUE", "-1", "5", "v1#x"));
        IssueRequest request = issueOf(
                lineOf(SECOND_PRODUCT, "1"), lineOf(FIRST_PRODUCT, "2"), lineOf(SECOND_PRODUCT, "3"));

        IssueResult result = service.issue(keeperOf(company), company, "v1", request);

        assertThat(result.created()).isTrue();
        assertThat(result.movements()).hasSize(2);
        InOrder order = inOrder(stock);
        order.verify(stock).decrease(company, branch, FIRST_PRODUCT, new BigDecimal("2"));
        order.verify(stock).decrease(company, branch, SECOND_PRODUCT, new BigDecimal("4"));
    }

    @Test
    void elReintentoDeUnaSalidaMultipleDevuelveLoYaAplicadoSinTocarElStock() {
        when(stock.findByBatchKey(company, "v1")).thenReturn(List.of(row("ISSUE", "-2", "8", "v1#a")));

        IssueResult result = service.issue(keeperOf(company), company, "v1", issueOf(lineOf(product, "2")));

        assertThat(result.created()).isFalse();
        assertThat(result.movements()).hasSize(1);
        verify(stock, never()).decrease(any(), any(), any(), any());
        verifyNoInteractions(references);
    }

    @Test
    void laClaveDeUnaSalidaMultipleReutilizadaConOtrasLineasDa409() {
        when(stock.findByBatchKey(company, "v1")).thenReturn(List.of(row("ISSUE", "-2", "8", "v1#a")));

        assertThatThrownBy(() -> service.issue(keeperOf(company), company, "v1", issueOf(lineOf(product, "3"))))
                .satisfies(ex -> assertStatus(ex, HttpStatus.CONFLICT));
    }

    private Caller keeperOf(UUID tenant) {
        return new Caller(UUID.randomUUID(), tenant, false, Set.of("WAREHOUSE_KEEPER"));
    }

    private static Caller cashierOf(UUID tenant) {
        return new Caller(UUID.randomUUID(), tenant, false, Set.of("CASHIER"));
    }

    private MovementRequest request(MovementType type, String quantity) {
        return new MovementRequest(branch, product, type, new BigDecimal(quantity), null);
    }

    private MovementRow row(String type, String delta, String resulting, String key) {
        return new MovementRow(UUID.randomUUID(), company, branch, product, type, new BigDecimal(delta),
                new BigDecimal(resulting), null, key, UUID.randomUUID(), OffsetDateTime.now());
    }

    private static void assertStatus(Throwable error, HttpStatus expected) {
        assertThat(error).isInstanceOfSatisfying(ApiException.class,
                ex -> assertThat(ex.getStatus()).isEqualTo(expected));
    }

    private void productIsActive() {
        when(stock.findByIdempotencyKey(any(), any())).thenReturn(Optional.empty());
        when(references.productStatus(company, product)).thenReturn("ACTIVE");
    }

    @Test
    void unMovimientoEnOtraEmpresaDa404YNoTocaNada() {
        UUID other = UUID.randomUUID();

        assertThatThrownBy(() -> service.record(keeperOf(other), company, "k", request(MovementType.RECEIPT, "5")))
                .satisfies(ex -> assertStatus(ex, HttpStatus.NOT_FOUND));
        verifyNoInteractions(stock, references);
    }

    @Test
    void unCajeroNoPuedeRegistrarMovimientos() {
        assertThatThrownBy(() -> service.record(cashierOf(company), company, "k", request(MovementType.RECEIPT, "5")))
                .satisfies(ex -> assertStatus(ex, HttpStatus.FORBIDDEN));
        verifyNoInteractions(stock, references);
    }

    @Test
    void lasCantidadesConSignoInvalidoDan400() {
        Caller keeper = keeperOf(company);

        assertThatThrownBy(() -> service.record(keeper, company, "k", request(MovementType.RECEIPT, "-5")))
                .satisfies(ex -> assertStatus(ex, HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> service.record(keeper, company, "k", request(MovementType.ISSUE, "0")))
                .satisfies(ex -> assertStatus(ex, HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> service.record(keeper, company, "k", request(MovementType.ADJUSTMENT, "0")))
                .satisfies(ex -> assertStatus(ex, HttpStatus.BAD_REQUEST));
        verifyNoInteractions(stock, references);
    }

    @Test
    void laClaveDeIdempotenciaEsObligatoria() {
        Caller keeper = keeperOf(company);

        assertThatThrownBy(() -> service.record(keeper, company, null, request(MovementType.RECEIPT, "5")))
                .satisfies(ex -> assertStatus(ex, HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> service.record(keeper, company, "   ", request(MovementType.RECEIPT, "5")))
                .satisfies(ex -> assertStatus(ex, HttpStatus.BAD_REQUEST));
        verifyNoInteractions(stock, references);
    }

    @Test
    void elReintentoConLaMismaClaveDevuelveElResultadoOriginalSinTocarElStock() {
        MovementRow original = row("RECEIPT", "5", "15", "k1");
        when(stock.findByIdempotencyKey(company, "k1")).thenReturn(Optional.of(original));

        MovementResult result = service.record(keeperOf(company), company, "k1", request(MovementType.RECEIPT, "5"));

        assertThat(result.created()).isFalse();
        assertThat(result.movement().id()).isEqualTo(original.id());
        verify(stock, never()).increase(any(), any(), any(), any());
        verify(stock, never()).decrease(any(), any(), any(), any());
        verifyNoInteractions(references);
    }

    @Test
    void unaClaveReutilizadaConOtraOperacionDa409() {
        when(stock.findByIdempotencyKey(company, "k1")).thenReturn(Optional.of(row("RECEIPT", "5", "15", "k1")));

        assertThatThrownBy(() -> service.record(keeperOf(company), company, "k1", request(MovementType.RECEIPT, "9")))
                .satisfies(ex -> assertStatus(ex, HttpStatus.CONFLICT));
    }

    @Test
    void unaSalidaSinStockSuficienteDa409YNoRegistraMovimiento() {
        productIsActive();
        when(stock.decrease(company, branch, product, new BigDecimal("50"))).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.record(keeperOf(company), company, "k", request(MovementType.ISSUE, "50")))
                .satisfies(ex -> assertStatus(ex, HttpStatus.CONFLICT));
        verify(stock, never()).insertMovement(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void unaEntradaDeUnProductoInactivoDa409() {
        when(stock.findByIdempotencyKey(any(), any())).thenReturn(Optional.empty());
        when(references.productStatus(company, product)).thenReturn("INACTIVE");

        assertThatThrownBy(() -> service.record(keeperOf(company), company, "k", request(MovementType.RECEIPT, "5")))
                .satisfies(ex -> assertStatus(ex, HttpStatus.CONFLICT));
        verify(stock, never()).increase(any(), any(), any(), any());
    }

    @Test
    void unProductoOSucursalInexistenteDa404SinMoverStock() {
        when(stock.findByIdempotencyKey(any(), any())).thenReturn(Optional.empty());
        when(references.productStatus(company, product)).thenThrow(ApiException.notFound());

        assertThatThrownBy(() -> service.record(keeperOf(company), company, "k", request(MovementType.RECEIPT, "5")))
                .satisfies(ex -> assertStatus(ex, HttpStatus.NOT_FOUND));
        verify(stock, never()).increase(any(), any(), any(), any());
    }

    @Test
    void laEntradaSumaStockYRegistraElMovimiento() {
        Caller keeper = keeperOf(company);
        productIsActive();
        when(stock.increase(company, branch, product, new BigDecimal("5"))).thenReturn(new BigDecimal("15"));
        when(stock.insertMovement(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(row("RECEIPT", "5", "15", "k"));

        MovementResult result = service.record(keeper, company, "k", request(MovementType.RECEIPT, "5"));

        assertThat(result.created()).isTrue();
        assertThat(result.movement().resultingQuantity()).isEqualByComparingTo("15");
        verify(stock).insertMovement(eq(company), eq(branch), eq(product), eq("RECEIPT"),
                eq(new BigDecimal("5")), eq(new BigDecimal("15")), isNull(), eq("k"), eq(keeper.userId()));
    }

    @Test
    void laSalidaRestaStockYRegistraElDeltaNegativo() {
        Caller keeper = keeperOf(company);
        productIsActive();
        when(stock.decrease(company, branch, product, new BigDecimal("3"))).thenReturn(Optional.of(new BigDecimal("7")));
        when(stock.insertMovement(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(row("ISSUE", "-3", "7", "k"));

        MovementResult result = service.record(keeper, company, "k", request(MovementType.ISSUE, "3"));

        assertThat(result.created()).isTrue();
        verify(stock).insertMovement(eq(company), eq(branch), eq(product), eq("ISSUE"),
                eq(new BigDecimal("-3")), eq(new BigDecimal("7")), isNull(), eq("k"), eq(keeper.userId()));
    }

    @Test
    void siOtraPeticionGanaLaCarreraPorLaMismaClaveSeDevuelveSuResultado() {
        MovementRow winner = row("RECEIPT", "5", "15", "k");
        when(stock.findByIdempotencyKey(company, "k")).thenReturn(Optional.empty(), Optional.of(winner));
        when(references.productStatus(company, product)).thenReturn("ACTIVE");
        when(stock.increase(company, branch, product, new BigDecimal("5"))).thenReturn(new BigDecimal("15"));
        when(stock.insertMovement(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new DuplicateKeyException("clave repetida"));

        MovementResult result = service.record(keeperOf(company), company, "k", request(MovementType.RECEIPT, "5"));

        assertThat(result.created()).isFalse();
        assertThat(result.movement().id()).isEqualTo(winner.id());
    }

    @Test
    void unCajeroNoPuedeRegistrarDevoluciones() {
        assertThatThrownBy(() -> service.returnStock(cashierOf(company), company, "d1", issueOf(lineOf(product, "1"))))
                .satisfies(ex -> assertStatus(ex, HttpStatus.FORBIDDEN));
        verifyNoInteractions(stock, references);
    }

    @Test
    void unaDevolucionSumaStockEnOrdenYRegistraElTipoReturn() {
        Caller manager = new Caller(UUID.randomUUID(), company, false, Set.of("STORE_MANAGER"));
        when(references.productStatus(any(), any())).thenReturn("ACTIVE");
        when(stock.increase(eq(company), eq(branch), any(), any())).thenReturn(new BigDecimal("7"));
        when(stock.insertMovementInBatch(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(row("RETURN", "2", "7", "d1#x"));

        IssueResult result = service.returnStock(manager, company, "d1",
                issueOf(lineOf(SECOND_PRODUCT, "1"), lineOf(FIRST_PRODUCT, "2")));

        assertThat(result.created()).isTrue();
        InOrder order = inOrder(stock);
        order.verify(stock).increase(company, branch, FIRST_PRODUCT, new BigDecimal("2"));
        order.verify(stock).increase(company, branch, SECOND_PRODUCT, new BigDecimal("1"));
        verify(stock).insertMovementInBatch(eq(company), eq(branch), eq(FIRST_PRODUCT), eq("RETURN"),
                eq(new BigDecimal("2")), eq(new BigDecimal("7")), any(), eq("d1#" + FIRST_PRODUCT),
                eq(manager.userId()), eq("d1"));
    }

    @Test
    void elReintentoDeUnaDevolucionDevuelveLoYaAplicadoSinTocarElStock() {
        when(stock.findByBatchKey(company, "d1")).thenReturn(List.of(row("RETURN", "2", "9", "d1#a")));

        IssueResult result = service.returnStock(keeperOf(company), company, "d1", issueOf(lineOf(product, "2")));

        assertThat(result.created()).isFalse();
        verify(stock, never()).increase(any(), any(), any(), any());
        verifyNoInteractions(references);
    }

    @Test
    void elTipoReturnNoSePuedeUsarEnMovimientos() {
        assertThatThrownBy(() -> service.record(keeperOf(company), company, "k", request(MovementType.RETURN, "5")))
                .satisfies(ex -> assertStatus(ex, HttpStatus.BAD_REQUEST));
        verifyNoInteractions(stock, references);
    }
}