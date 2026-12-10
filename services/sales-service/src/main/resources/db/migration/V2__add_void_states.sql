ALTER TABLE sales DROP CONSTRAINT sales_status_check;

ALTER TABLE sales ADD CONSTRAINT ck_sales_status
    CHECK (status IN ('PENDING', 'CONFIRMED', 'REJECTED', 'VOID_PENDING', 'VOIDED'));

ALTER TABLE sales ADD COLUMN void_reason varchar(255);
ALTER TABLE sales ADD COLUMN voided_by uuid;
ALTER TABLE sales ADD COLUMN voided_at timestamptz;