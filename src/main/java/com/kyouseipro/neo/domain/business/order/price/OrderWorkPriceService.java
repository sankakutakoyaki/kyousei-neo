package com.kyouseipro.neo.domain.business.order.price;

import java.sql.Date;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import org.springframework.stereotype.Service;

import com.kyouseipro.neo.common.exception.BusinessException;
import com.kyouseipro.neo.sql.provider.Tables;
import com.kyouseipro.neo.sql.repository.BaseSqlRepository;
import com.kyouseipro.neo.sql.repository.SqlRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class OrderWorkPriceService {

    private final SqlRepository sqlRepository;
    private final BaseSqlRepository baseRepository;

    // サーバー側で管理する単価関連項目
    private static final List<String> PRICE_FIELDS = List.of(
        "workMasterId",
        "orderWorkClientPrice",
        "orderWorkEvaluationPrice",
        "orderWorkPartnerPrice",
        "priceBasisDate",
        "workMasterClientPriceId",
        "clientPriceVersion"
    );

    // クライアントから送信された単価管理項目を除外する
    public void removePriceFields(Map<String, Object> params) {

        params.keySet().removeIf(key ->
            PRICE_FIELDS.stream().anyMatch(field ->
                normalizeKey(field).equals(normalizeKey(key))
            )
        );
    }

    private String normalizeKey(String key) {
        return key.replace("_", "").toLowerCase(Locale.ROOT);
    }

    // 新規作業明細にマスター単価を保存する
    public void captureForNewWork(Long orderId, Map<String, Object> params) {

        removePriceFields(params);

        String workCode = Objects.toString(params.get("orderWorkCode"), "").trim();

        // 作業コードなしの手入力明細はマスターと紐付けない
        if (workCode.isEmpty()) return;

        String statement = """
            SELECT
                w.work_master_id,
                w.evaluation_price AS order_work_evaluation_price,
                w.partner_price AS order_work_partner_price,
                CONVERT(char(10), o.visit_date, 23) AS price_basis_date,
                cp.work_master_client_price_id,
                cp.client_price AS order_work_client_price,
                cp.version AS client_price_version
            FROM dbo.orders o
            CROSS JOIN dbo.work_masters w
            OUTER APPLY (
                SELECT TOP (1)
                    p.work_master_client_price_id,
                    p.client_price,
                    p.version
                FROM dbo.work_master_client_prices p
                WHERE p.work_master_id = w.work_master_id
                    AND p.client_company_id = o.prime_constractor_id
                    AND p.effective_from <= o.visit_date
                    AND p.state = 0
                ORDER BY p.effective_from DESC,
                    p.work_master_client_price_id DESC
            ) cp
            WHERE o.order_id = ?
                AND o.state = 0
                AND w.work_code = ?
                AND w.state = 0
            """;

        var rows = sqlRepository.selectMap(statement, List.of(orderId, workCode));

        if (rows.size() != 1) {
            throw new BusinessException(
                "作業コードを確認してください：" + workCode
            );
        }

        var row = rows.get(0);

        // 保存時点の単価と参照先を記録する
        for (String field : PRICE_FIELDS) {
            params.put(field, row.get(field));
        }

        var basisDate = row.get("priceBasisDate");

        params.put("priceBasisDate",
            basisDate == null ? null : Date.valueOf(basisDate.toString())
        );
    }

    // 既存作業明細は登録時の単価を維持する
    public void preserveExistingWork(
        Long orderId, Long orderWorkId, Map<String, Object> params
    ) {

        removePriceFields(params);

        var rows = sqlRepository.selectMap("""
            SELECT order_work_code
            FROM dbo.order_works
            WHERE order_work_id = ?
                AND order_id = ?
                AND state = 0
            """, List.of(orderWorkId, orderId));

        if (rows.size() != 1) {
            throw new BusinessException("作業明細が見つかりません。");
        }

        // 作業コードだけを変更して単価との対応が崩れることを防ぐ
        String oldCode = Objects.toString(
            rows.get(0).get("orderWorkCode"), ""
        ).trim();

        if (params.containsKey("orderWorkCode")) {
            String newCode = Objects.toString(
                params.get("orderWorkCode"), ""
            ).trim();

            if (!oldCode.equals(newCode)) {
                throw new BusinessException(
                    "作業コードを変更する場合は、明細を削除して再追加してください。"
                );
            }
        }

        params.keySet().removeIf(key ->
            normalizeKey(key).equals("orderworkcode")
        );
    }

    // 荷主別単価の適用条件
    public record PriceContext(
        Long clientId,
        String visitDate,
        String orderStatus
    ) {
        public boolean differsFrom(PriceContext other) {
            return !Objects.equals(clientId, other.clientId())
                || !Objects.equals(visitDate, other.visitDate());
        }
    }

    // 現在の荷主・訪問日を取得する
    public PriceContext getPriceContext(Long orderId) {

        var rows = sqlRepository.selectMap("""
            SELECT
                prime_constractor_id,
                CONVERT(char(10), visit_date, 23) AS visit_date,
                order_status
            FROM dbo.orders
            WHERE order_id = ?
                AND state = 0
            """, List.of(orderId));

        if (rows.size() != 1) {
            throw new BusinessException("受注が見つかりません。");
        }

        var row = rows.get(0);

        return new PriceContext(
            ((Number) row.get("primeConstractorId")).longValue(),
            Objects.toString(row.get("visitDate"), null),
            Objects.toString(row.get("orderStatus"), null)
        );
    }

    // 荷主または訪問日の変更時に荷主請求単価を再取得する
    public boolean refreshClientPrice(
        Long orderId,
        Long orderWorkId,
        Map<String, Object> params
    ) {

        var rows = sqlRepository.selectMap("""
            SELECT
                CONVERT(char(10), o.visit_date, 23) AS price_basis_date,
                cp.work_master_client_price_id,
                cp.client_price AS order_work_client_price,
                cp.version AS client_price_version
            FROM dbo.order_works w
            INNER JOIN dbo.orders o
                ON o.order_id = w.order_id
            OUTER APPLY (
                SELECT TOP (1)
                    p.work_master_client_price_id,
                    p.client_price,
                    p.version
                FROM dbo.work_master_client_prices p
                WHERE p.work_master_id = w.work_master_id
                    AND p.client_company_id = o.prime_constractor_id
                    AND p.effective_from <= o.visit_date
                    AND p.state = 0
                ORDER BY p.effective_from DESC,
                    p.work_master_client_price_id DESC
            ) cp
            WHERE w.order_id = ?
                AND w.order_work_id = ?
                AND w.state = 0
                AND o.state = 0
                AND w.work_master_id IS NOT NULL
            """, List.of(orderId, orderWorkId));

        // マスターと紐付いていない手入力明細は対象外
        if (rows.isEmpty()) return false;

        var row = rows.get(0);
        var basisDate = row.get("priceBasisDate");

        params.put("priceBasisDate",
            basisDate == null ? null : Date.valueOf(basisDate.toString()));

        params.put("orderWorkClientPrice", row.get("orderWorkClientPrice"));
        params.put("workMasterClientPriceId", row.get("workMasterClientPriceId"));
        params.put("clientPriceVersion", row.get("clientPriceVersion"));

        return true;
    }

    // 実際の作業日を基準に荷主請求単価を確定する
    public void finalizeClientPrices(
        Long orderId, LocalDate workDate, String editor
    ) {

        Date basisDate = Date.valueOf(workDate);

        var rows = sqlRepository.selectMap("""
            SELECT
                w.order_work_id,
                w.version,
                w.order_work_client_price AS old_client_price,
                w.work_master_client_price_id AS old_client_price_id,
                w.client_price_version AS old_client_price_version,
                CONVERT(char(10), w.price_basis_date, 23) AS old_basis_date,
                cp.client_price AS order_work_client_price,
                cp.work_master_client_price_id,
                cp.version AS client_price_version
            FROM dbo.order_works w
            INNER JOIN dbo.orders o
                ON o.order_id = w.order_id
            OUTER APPLY (
                SELECT TOP (1)
                    p.work_master_client_price_id,
                    p.client_price,
                    p.version
                FROM dbo.work_master_client_prices p
                WHERE p.work_master_id = w.work_master_id
                    AND p.client_company_id = o.prime_constractor_id
                    AND p.effective_from <= ?
                    AND p.state = 0
                ORDER BY p.effective_from DESC,
                    p.work_master_client_price_id DESC
            ) cp
            WHERE w.order_id = ?
                AND w.state = 0
                AND o.state = 0
                AND w.work_master_id IS NOT NULL
            """, List.of(basisDate, orderId));

        for (var row : rows) {

            // 単価・参照先・適用日に変更がなければ更新しない
            boolean unchanged =
                Objects.equals(
                    row.get("oldClientPrice"),
                    row.get("orderWorkClientPrice")
                )
                && Objects.equals(
                    row.get("oldClientPriceId"),
                    row.get("workMasterClientPriceId")
                )
                && Objects.equals(
                    row.get("oldClientPriceVersion"),
                    row.get("clientPriceVersion")
                )
                && Objects.equals(
                    row.get("oldBasisDate"),
                    workDate.toString()
                );

            if (unchanged) continue;

            Map<String, Object> params = new LinkedHashMap<>();

            params.put("orderWorkId", row.get("orderWorkId"));
            params.put("version", row.get("version"));
            params.put("orderWorkClientPrice", row.get("orderWorkClientPrice"));
            params.put("workMasterClientPriceId", row.get("workMasterClientPriceId"));
            params.put("clientPriceVersion", row.get("clientPriceVersion"));
            params.put("priceBasisDate", basisDate);

            baseRepository.update(Tables.ORDER_WORK_BY_IDS, params, editor);
        }
    }
}