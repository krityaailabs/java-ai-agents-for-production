-- NIMBUS CORE DB. Restored from the 2019 dump. Nobody wrote down what the columns mean.
CREATE TABLE cust_mst (
    cust_id  INT PRIMARY KEY,
    cust_nm  VARCHAR(80) NOT NULL,
    msisdn   VARCHAR(15) NOT NULL,
    plan_cd  VARCHAR(10) NOT NULL,
    stat     CHAR(1)     NOT NULL,
    crt_dt   DATE        NOT NULL
);

CREATE TABLE bl_hdr (
    bl_id    INT PRIMARY KEY,
    cust_id  INT     NOT NULL,
    bl_prd   CHAR(6) NOT NULL,
    amt_due  INT     NOT NULL,
    due_dt   DATE    NOT NULL,
    stat     CHAR(1) NOT NULL
);

CREATE TABLE bl_ln (
    bl_id    INT          NOT NULL,
    ln_no    INT          NOT NULL,
    chrg_cd  VARCHAR(8)   NOT NULL,
    dscr     VARCHAR(120) NOT NULL,
    amt      INT          NOT NULL,
    PRIMARY KEY (bl_id, ln_no)
);

CREATE INDEX bl_hdr_cust_ix ON bl_hdr (cust_id, bl_prd);
