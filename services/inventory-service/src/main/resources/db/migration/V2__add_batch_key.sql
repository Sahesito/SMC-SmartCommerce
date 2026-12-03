ALTER TABLE stock_movements ADD COLUMN batch_key varchar(100);

CREATE INDEX ix_stock_movements_batch
    ON stock_movements (company_id, batch_key)
    WHERE batch_key IS NOT NULL;