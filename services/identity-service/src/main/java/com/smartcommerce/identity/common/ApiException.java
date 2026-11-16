package com.smartcommerce.identity.common;

import org.springframework.http.HttpStatus;

public class ApiException extends RuntimeException {

    private final HttpStatus status;

    public ApiException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public static ApiException unauthorized() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "No autenticado");
    }

    public static ApiException forbidden() {
        return new ApiException(HttpStatus.FORBIDDEN, "No tiene permiso para esta operación");
    }

    public static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "Recurso no encontrado");
    }

    public static ApiException conflict(String message) {
        return new ApiException(HttpStatus.CONFLICT, message);
    }

    public static ApiException badRequest(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }
}