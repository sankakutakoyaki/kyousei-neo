package com.kyouseipro.neo.sql.query.master.work;

public final class WorkMasterClientPriceQuery {

    private WorkMasterClientPriceQuery() {}

    // 指定日以前で最新の荷主別請求単価を取得する
    public static final String LIST_SQL = """
        SELECT
            w.work_master_id,
            w.work_code,
            w.work_name,
            p.work_master_client_price_id,
            p.client_price,
            CONVERT(char(10), p.effective_from, 23) AS effective_from,
            p.version
        FROM dbo.work_masters w
        OUTER APPLY (
            SELECT TOP (1)
                cp.work_master_client_price_id,
                cp.client_price,
                cp.effective_from,
                cp.version
            FROM dbo.work_master_client_prices cp
            WHERE cp.work_master_id = w.work_master_id
                AND cp.client_company_id = ?
                AND cp.effective_from <= ?
                AND cp.state = 0
            ORDER BY cp.effective_from DESC
        ) p
        WHERE w.state = 0
        ORDER BY w.work_code, w.work_master_id
        """;
}