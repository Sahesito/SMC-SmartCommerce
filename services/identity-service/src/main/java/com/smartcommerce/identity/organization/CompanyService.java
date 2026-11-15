package com.smartcommerce.identity.organization;

import com.smartcommerce.identity.common.ApiException;
import com.smartcommerce.identity.security.Caller;
import com.smartcommerce.identity.security.TenantGuard;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class CompanyService {

    private static final String DUPLICATE_TAX_ID = "Ya existe una empresa con ese identificador fiscal";

    private final CompanyRepository companies;

    public CompanyService(CompanyRepository companies) {
        this.companies = companies;
    }

    @Transactional(readOnly = true)
    public List<Company> list(Caller caller) {
        if (caller.platformAdmin()) {
            return companies.findAll();
        }
        if (caller.tenantId() == null) {
            return List.of();
        }
        return companies.findById(caller.tenantId()).map(List::of).orElse(List.of());
    }

    @Transactional(readOnly = true)
    public Company get(Caller caller, UUID id) {
        TenantGuard.requireCompanyAccess(caller, id);
        return companies.findById(id).orElseThrow(ApiException::notFound);
    }

    @Transactional
    public Company create(Caller caller, CompanyRequest request) {
        TenantGuard.requirePlatformAdmin(caller);
        String taxId = normalize(request.taxId());
        if (taxId != null && companies.findByTaxId(taxId).isPresent()) {
            throw ApiException.conflict(DUPLICATE_TAX_ID);
        }
        Company company = new Company(request.name().trim(), taxId);
        if (request.status() != null) {
            company.setStatus(request.status());
        }
        return companies.save(company);
    }

    @Transactional
    public Company update(Caller caller, UUID id, CompanyRequest request) {
        TenantGuard.requireCompanyAccess(caller, id);
        TenantGuard.requireCompanyAdmin(caller);
        Company company = companies.findById(id).orElseThrow(ApiException::notFound);
        company.setName(request.name().trim());
        // El identificador fiscal y el estado solo los cambia el administrador de plataforma.
        if (caller.platformAdmin()) {
            String taxId = normalize(request.taxId());
            if (taxId != null) {
                companies.findByTaxId(taxId)
                        .filter(other -> !other.getId().equals(id))
                        .ifPresent(other -> {
                            throw ApiException.conflict(DUPLICATE_TAX_ID);
                        });
            }
            company.setTaxId(taxId);
            if (request.status() != null) {
                company.setStatus(request.status());
            }
        }
        return company;
    }

    private static String normalize(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}