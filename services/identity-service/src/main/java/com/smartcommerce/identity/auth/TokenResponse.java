package com.smartcommerce.identity.auth;

public record TokenResponse(String accessToken, String refreshToken, String tokenType, long expiresIn) {
}