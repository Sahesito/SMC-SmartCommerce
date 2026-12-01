package com.smartcommerce.inventory.stock;

/** created = false significa que se devolvió el resultado de una petición anterior con la misma clave. */
public record MovementResult(MovementResponse movement, boolean created) {
}