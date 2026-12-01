CREATE TABLE stock_levels (
                              company_id uuid          NOT NULL,
                              branch_id  uuid          NOT NULL,
                              product_id uuid          NOT NULL,
                              quantity   numeric(14,3) NOT NULL DEFAULT 0 CHECK (quantity >= 0),
                              updated_at timestamptz   NOT NULL DEFAULT now(),
                              PRIMARY KEY (company_id, branch_id, product_id)
);

CREATE TABLE stock_movements (
                                 id                 uuid PRIMARY KEY DEFAULT gen_random_uuid(),
                                 company_id         uuid          NOT NULL,
                                 branch_id          uuid          NOT NULL,
                                 product_id         uuid          NOT NULL,
                                 type               varchar(20)   NOT NULL,
                                 quantity_delta     numeric(14,3) NOT NULL,
                                 resulting_quantity numeric(14,3) NOT NULL CHECK (resulting_quantity >= 0),
                                 reason             varchar(255),
                                 idempotency_key    varchar(100)  NOT NULL,
                                 created_by         uuid          NOT NULL,
                                 created_at         timestamptz   NOT NULL DEFAULT now(),
                                 CONSTRAINT uq_stock_movements_idempotency UNIQUE (company_id, idempotency_key),
                                 CONSTRAINT ck_stock_movements_type CHECK (
                                     (type = 'RECEIPT'    AND quantity_delta > 0) OR
                                     (type = 'ISSUE'      AND quantity_delta < 0) OR
                                     (type = 'ADJUSTMENT' AND quantity_delta <> 0))
);

CREATE INDEX ix_stock_movements_history
    ON stock_movements (company_id, branch_id, product_id, created_at DESC);

CREATE FUNCTION reject_stock_movement_changes() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'stock_movements es de solo agregado: no admite UPDATE ni DELETE';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_stock_movements_append_only
    BEFORE UPDATE OR DELETE ON stock_movements
    FOR EACH ROW EXECUTE FUNCTION reject_stock_movement_changes();