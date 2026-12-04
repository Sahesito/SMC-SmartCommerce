package com.smartcommerce.sales.sale;

/** created = false significa que se devolvió una venta que ya existía (reintento con la misma clave). */
public record SaleResult(SaleResponse sale, boolean created) {
}