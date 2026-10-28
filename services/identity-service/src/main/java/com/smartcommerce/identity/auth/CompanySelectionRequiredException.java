package com.smartcommerce.identity.auth;

import org.springframework.http.HttpStatus;

import java.util.List;

public class CompanySelectionRequiredException extends AuthException {

    private final List<CompanyOption> companies;

    public CompanySelectionRequiredException(List<CompanyOption> companies) {
        super(HttpStatus.CONFLICT, "El usuario pertenece a varias empresas: indique companyId");
        this.companies = companies;
    }

    public List<CompanyOption> getCompanies() {
        return companies;
    }
}