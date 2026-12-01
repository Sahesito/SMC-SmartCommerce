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

class InventoryServiceTest {

    private final StockRepository stock = mock(StockRepository.class);
    private final ReferenceChecker references = mock(ReferenceChecker.class);
    private final TransactionTemplate tx = new TransactionTemplate(mock(PlatformTransactionManager.class));
    private final InventoryService service = new InventoryService(stock, references, tx);

    private final UUID company = UUID.randomUUID();
    private final UUID branch = UUID.randomUUID();
    private final UUID product = UUID.randomUUID();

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
}