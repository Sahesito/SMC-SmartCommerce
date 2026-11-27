CREATE TABLE categories (
                            id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),
                            company_id uuid         NOT NULL,
                            name       varchar(100) NOT NULL,
                            parent_id  uuid         REFERENCES categories (id),
                            status     varchar(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
                            created_at timestamptz  NOT NULL DEFAULT now(),
                            updated_at timestamptz  NOT NULL DEFAULT now(),
                            CONSTRAINT uq_categories_company_name UNIQUE (company_id, name)
);
CREATE INDEX ix_categories_company ON categories (company_id);

CREATE TABLE products (
                          id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
                          company_id   uuid         NOT NULL,
                          sku          varchar(50)  NOT NULL,
                          name         varchar(200) NOT NULL,
                          description  text,
                          category_id  uuid         REFERENCES categories (id),
                          unit         varchar(20)  NOT NULL DEFAULT 'UNIT',
                          barcode      varchar(50),
                          status       varchar(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
                          created_at   timestamptz  NOT NULL DEFAULT now(),
                          updated_at   timestamptz  NOT NULL DEFAULT now(),
                          CONSTRAINT uq_products_company_sku UNIQUE (company_id, sku)
);
CREATE INDEX ix_products_company ON products (company_id);
CREATE INDEX ix_products_barcode  ON products (barcode) WHERE barcode IS NOT NULL;