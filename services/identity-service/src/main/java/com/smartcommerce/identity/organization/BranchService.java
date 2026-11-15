package com.smartcommerce.identity.organization;

import com.smartcommerce.identity.common.ApiException;
import com.smartcommerce.identity.security.Caller;
import com.smartcommerce.identity.security.TenantGuard;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class BranchService {

    private final BranchRepository branches;
    private final CompanyRepository companies;

    public BranchService(BranchRepository branches, CompanyRepository companies) {
        this.branches = branches;
        this.companies = companies;
    }

    @Transactional(readOnly = true)
    public List<Branch> list(Caller caller, UUID companyId) {
        TenantGuard.requireCompanyAccess(caller, companyId);
        requireCompanyExists(companyId);
        return branches.findByCompanyId(companyId);
    }

    @Transactional(readOnly = true)
    public Branch get(Caller caller, UUID companyId, UUID branchId) {
        TenantGuard.requireCompanyAccess(caller, companyId);
        // Búsqueda acotada a la empresa: una sucursal ajena no se alcanza ni conociendo su id.
        return branches.findByIdAndCompanyId(branchId, companyId).orElseThrow(ApiException::notFound);
    }

    @Transactional
    public Branch create(Caller caller, UUID companyId, BranchRequest request) {
        TenantGuard.requireCompanyAccess(caller, companyId);
        TenantGuard.requireCompanyAdmin(caller);
        requireCompanyExists(companyId);
        String code = normalizeCode(request.code());
        if (branches.existsByCompanyIdAndCode(companyId, code)) {
            throw ApiException.conflict("Ya existe una sucursal con ese código en la empresa");
        }
        Branch branch = new Branch(companyId, code, request.name().trim(), blankToNull(request.address()));
        if (request.status() != null) {
            branch.setStatus(request.status());
        }
        return branches.save(branch);
    }

    @Transactional
    public Branch update(Caller caller, UUID companyId, UUID branchId, BranchRequest request) {
        TenantGuard.requireCompanyAccess(caller, companyId);
        TenantGuard.requireCompanyAdmin(caller);
        Branch branch = branches.findByIdAndCompanyId(branchId, companyId).orElseThrow(ApiException::notFound);
        // El código no cambia: otros módulos lo usarán como referencia estable.
        branch.setName(request.name().trim());
        branch.setAddress(blankToNull(request.address()));
        if (request.status() != null) {
            branch.setStatus(request.status());
        }
        return branch;
    }

    private void requireCompanyExists(UUID companyId) {
        if (!companies.existsById(companyId)) {
            throw ApiException.notFound();
        }
    }

    private static String normalizeCode(String code) {
        return code.trim().toUpperCase(Locale.ROOT);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}