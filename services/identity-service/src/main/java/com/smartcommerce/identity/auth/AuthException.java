package com.smartcommerce.identity.auth;

import org.springframework.http.HttpStatus;

public class AuthException extends RuntimeException {

    private final HttpStatus status;

    public AuthException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public static AuthException invalidCredentials() {
        return new AuthException(HttpStatus.UNAUTHORIZED, "Credenciales inválidas o cuenta no disponible");
    }

    public static AuthException invalidRefresh() {
        return new AuthException(HttpStatus.UNAUTHORIZED, "Refresh token inválido o vencido");
    }

    public static AuthException noCompany() {
        return new AuthException(HttpStatus.FORBIDDEN, "El usuario no pertenece a ninguna empresa activa");
    }

    public static AuthException companyNotAllowed() {
        return new AuthException(HttpStatus.FORBIDDEN, "El usuario no tiene acceso a la empresa indicada");
    }
}