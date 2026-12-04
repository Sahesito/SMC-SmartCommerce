CREATE TABLE product_prices (
                                company_id uuid          NOT NULL,
                                product_id uuid          NOT NULL,
                                unit_price numeric(14,2) NOT NULL CHECK (unit_price >= 0),
                                updated_at timestamptz   NOT NULL DEFAULT now(),
                                PRIMARY KEY (company_id, product_id)
);

CREATE TABLE sales (
                       id               uuid PRIMARY KEY DEFAULT gen_random_uuid(),
                       company_id       uuid          NOT NULL,
                       branch_id        uuid          NOT NULL,
                       status           varchar(20)   NOT NULL CHECK (status IN ('PENDING', 'CONFIRMED', 'REJECTED')),
                       total            numeric(14,2) NOT NULL CHECK (total >= 0),
                       client_key       varchar(100)  NOT NULL,
                       rejection_reason varchar(255),
                       created_by       uuid          NOT NULL,
                       created_at       timestamptz   NOT NULL DEFAULT now(),
                       updated_at       timestamptz   NOT NULL DEFAULT now(),
                       CONSTRAINT uq_sales_client_key UNIQUE (company_id, client_key)
);

CREATE INDEX ix_sales_company_created ON sales (company_id, created_at DESC);

CREATE TABLE sale_lines (
                            id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),
                            sale_id    uuid          NOT NULL REFERENCES sales (id),
                            product_id uuid          NOT NULL,
                            quantity   numeric(14,3) NOT NULL CHECK (quantity > 0),
                            unit_price numeric(14,2) NOT NULL CHECK (unit_price >= 0),
                            line_total numeric(14,2) NOT NULL CHECK (line_total >= 0),
                            CONSTRAINT uq_sale_lines_product UNIQUE (sale_id, product_id)
);