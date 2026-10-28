CREATE TABLE companies (
    id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    name       varchar(150) NOT NULL,
    tax_id     varchar(20),
    status     varchar(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    created_at timestamptz  NOT NULL DEFAULT now(),
    updated_at timestamptz  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_companies_tax_id ON companies (tax_id) WHERE tax_id IS NOT NULL;

CREATE TABLE branches (
    id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid         NOT NULL REFERENCES companies (id),
    code       varchar(30)  NOT NULL,
    name       varchar(150) NOT NULL,
    address    varchar(255),
    status     varchar(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    created_at timestamptz  NOT NULL DEFAULT now(),
    updated_at timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT uq_branches_company_code UNIQUE (company_id, code),
    CONSTRAINT uq_branches_id_company UNIQUE (id, company_id)
);

CREATE TABLE users (
    id                    uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    email                 varchar(255) NOT NULL,
    password_hash         varchar(100) NOT NULL,
    full_name             varchar(150) NOT NULL,
    is_platform_admin     boolean      NOT NULL DEFAULT false,
    status                varchar(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'DISABLED')),
    failed_login_attempts integer      NOT NULL DEFAULT 0,
    locked_until          timestamptz,
    created_at            timestamptz  NOT NULL DEFAULT now(),
    updated_at            timestamptz  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_users_email ON users (lower(email));

CREATE TABLE roles (
    id   uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code varchar(50)  NOT NULL UNIQUE,
    name varchar(100) NOT NULL
);

CREATE TABLE memberships (
    id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id    uuid        NOT NULL REFERENCES users (id),
    company_id uuid        NOT NULL REFERENCES companies (id),
    branch_id  uuid,
    role_id    uuid        NOT NULL REFERENCES roles (id),
    status     varchar(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT fk_memberships_branch_company
        FOREIGN KEY (branch_id, company_id) REFERENCES branches (id, company_id),
    CONSTRAINT uq_memberships UNIQUE NULLS NOT DISTINCT (user_id, company_id, branch_id, role_id)
);
CREATE INDEX ix_memberships_user ON memberships (user_id);
CREATE INDEX ix_memberships_company ON memberships (company_id);