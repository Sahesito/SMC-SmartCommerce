package com.smartcommerce.sales.sale;

import jakarta.validation.constraints.Size;

public record VoidRequest(@Size(max = 255) String reason) {
}