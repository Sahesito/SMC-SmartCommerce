package com.smartcommerce.inventory.stock;

import java.util.List;

/** created = false significa que se devolvió el resultado de una petición anterior con la misma clave. */
public record IssueResult(List<MovementResponse> movements, boolean created) {
}