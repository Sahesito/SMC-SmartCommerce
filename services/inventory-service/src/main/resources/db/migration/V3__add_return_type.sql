ALTER TABLE stock_movements DROP CONSTRAINT ck_stock_movements_type;

ALTER TABLE stock_movements ADD CONSTRAINT ck_stock_movements_type CHECK (
    (type = 'RECEIPT'    AND quantity_delta > 0) OR
    (type = 'RETURN'     AND quantity_delta > 0) OR
    (type = 'ISSUE'      AND quantity_delta < 0) OR
    (type = 'ADJUSTMENT' AND quantity_delta <> 0));