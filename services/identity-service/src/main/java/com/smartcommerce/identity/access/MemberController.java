package com.smartcommerce.identity.access;

import com.smartcommerce.identity.security.CallerProvider;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/companies/{companyId}")
public class MemberController {

    private final MemberService service;
    private final CallerProvider callers;

    public MemberController(MemberService service, CallerProvider callers) {
        this.service = service;
        this.callers = callers;
    }

    @GetMapping("/users")
    public List<MemberResponse> list(@PathVariable UUID companyId) {
        return service.list(callers.current(), companyId);
    }

    @PostMapping("/users")
    @ResponseStatus(HttpStatus.CREATED)
    public MemberResponse create(@PathVariable UUID companyId, @Valid @RequestBody CreateUserRequest request) {
        return service.create(callers.current(), companyId, request);
    }

    @PutMapping("/memberships/{membershipId}")
    public MemberResponse update(@PathVariable UUID companyId, @PathVariable UUID membershipId,
                                 @Valid @RequestBody UpdateMembershipRequest request) {
        return service.updateMembership(callers.current(), companyId, membershipId, request);
    }
}