package com.kyouseipro.neo.domain.master.work.application;

import java.sql.Date;
import java.time.LocalDate;
import java.util.*;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.kyouseipro.neo.common.enums.code.ClientCategory;
import com.kyouseipro.neo.common.exception.BusinessException;
import com.kyouseipro.neo.sql.model.TableMeta;
import com.kyouseipro.neo.sql.query.master.work.WorkMasterClientPriceQuery;
import com.kyouseipro.neo.sql.repository.BaseSqlRepository;
import com.kyouseipro.neo.sql.repository.SqlRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class WorkMasterClientPriceService {

    private final SqlRepository sql;
    private final BaseSqlRepository base;

    private static final TableMeta TABLE = new TableMeta(
        "work_master_client_prices",
        "workMasterClientPriceId",
        "state",
        "version"
    );

    // 適用開始日が同じ既存行を更新する場合は、IDとバージョンも受け取る
    public record PriceRow(
        Long workMasterId,
        Integer clientPrice,
        Long expectedPriceId,
        Integer expectedVersion
    ) {}

    // 有効な荷主一覧を取得する
    @Transactional(readOnly = true)
    public List<Map<String, Object>> findClients() {
        return sql.selectMap("""
            SELECT company_id, name
            FROM dbo.companies
            WHERE category = ? AND state = 0
            ORDER BY name, company_id
            """, List.of(ClientCategory.SHIPPER.getCode()));
    }

    // 指定日以前の有効な契約単価を取得する
    @Transactional(readOnly = true)
    public List<Map<String, Object>> find(
            int clientCompanyId, LocalDate effectiveFrom) {

        requireClient(clientCompanyId, false);

        if (effectiveFrom == null) {
            throw new BusinessException("適用開始日を入力してください。");
        }

        return sql.selectMap(
            WorkMasterClientPriceQuery.LIST_SQL,
            List.of(clientCompanyId, Date.valueOf(effectiveFrom))
        );
    }

    // 荷主別請求単価を一括保存する
    @Transactional
    public int save(
            int clientCompanyId,
            LocalDate effectiveFrom,
            List<PriceRow> rows,
            String editor) {

        requireClient(clientCompanyId, true);

        if (effectiveFrom == null) {
            throw new BusinessException("適用開始日を入力してください。");
        }

        if (rows == null || rows.isEmpty()) {
            throw new BusinessException("保存する単価がありません。");
        }

        if (rows.size() > 1000) {
            throw new BusinessException("一度に保存できるのは1000件までです。");
        }

        if (editor == null || editor.isBlank()) {
            throw new BusinessException("ログイン情報を確認してください。");
        }

        // 入力値と作業IDの重複を確認する
        Set<Long> workIds = new HashSet<>();

        for (PriceRow row : rows) {
            if (row == null
                    || row.workMasterId() == null
                    || row.workMasterId() <= 0
                    || row.clientPrice() == null
                    || row.clientPrice() < 0) {
                throw new BusinessException("作業コード・請求単価を確認してください。");
            }

            if (!workIds.add(row.workMasterId())) {
                throw new BusinessException("同じ作業が重複しています。");
            }

            if ((row.expectedPriceId() == null)
                    != (row.expectedVersion() == null)) {
                throw new BusinessException("単価一覧を開き直してください。");
            }

            if (row.expectedPriceId() != null
                    && (row.expectedPriceId() <= 0
                        || row.expectedVersion() < 0)) {
                throw new BusinessException("単価一覧を開き直してください。");
            }
        }

        // ロック取得順序を統一する
        List<PriceRow> sorted = new ArrayList<>(rows);
        sorted.sort(Comparator.comparingLong(PriceRow::workMasterId));

        int count = 0;

        for (PriceRow row : sorted) {
            requireWork(row.workMasterId());

            // 同じ適用開始日の登録があるかロックして確認
            var existing = sql.selectMap("""
                SELECT
                    work_master_client_price_id,
                    client_price,
                    version
                FROM dbo.work_master_client_prices
                    WITH (UPDLOCK, HOLDLOCK)
                WHERE work_master_id = ?
                    AND client_company_id = ?
                    AND effective_from = ?
                    AND state = 0
                """, List.of(
                    row.workMasterId(),
                    clientCompanyId,
                    Date.valueOf(effectiveFrom)
                ));

            Map<String, Object> data = new LinkedHashMap<>();

            if (existing.isEmpty()) {
                // 新しい適用開始日の単価を追加する
                if (row.expectedPriceId() != null) {
                    throw new BusinessException("単価が更新されています。検索し直してください。");
                }

                data.put("workMasterId", row.workMasterId());
                data.put("clientCompanyId", clientCompanyId);
                data.put("clientPrice", row.clientPrice());
                data.put("effectiveFrom", Date.valueOf(effectiveFrom));
                data.put("state", 0);

                base.insert(TABLE, data, editor);
                count++;

            } else {
                // 同じ適用開始日の設定を更新する
                var current = existing.get(0);

                long id = ((Number) current.get(
                    "workMasterClientPriceId")).longValue();

                int version = ((Number) current.get(
                    "version")).intValue();

                if (!Objects.equals(row.expectedPriceId(), id)
                        || !Objects.equals(row.expectedVersion(), version)) {
                    throw new BusinessException(
                        "単価が更新されています。検索し直してください。"
                    );
                }

                int oldPrice = ((Number) current.get("clientPrice")).intValue();

                // 金額に変更がなければ更新しない
                if (oldPrice == row.clientPrice()) continue;

                data.put("workMasterClientPriceId", id);
                data.put("version", version);
                data.put("clientPrice", row.clientPrice());

                base.update(TABLE, data, editor);
                count++;
            }
        }

        return count;
    }

    // 有効な荷主であることを確認する
    private void requireClient(int clientCompanyId, boolean lock) {
        String statement = """
            SELECT company_id
            FROM dbo.companies
            """ + (lock ? " WITH (HOLDLOCK) " : " ") + """
            WHERE company_id = ?
                AND category = ?
                AND state = 0
            """;

        if (sql.selectMap(statement, List.of(
                clientCompanyId,
                ClientCategory.SHIPPER.getCode()
            )).isEmpty()) {
            throw new BusinessException("有効な荷主を選択してください。");
        }
    }

    // 有効な作業マスターであることを確認する
    private void requireWork(long workMasterId) {
        var rows = sql.selectMap("""
            SELECT work_master_id
            FROM dbo.work_masters WITH (HOLDLOCK)
            WHERE work_master_id = ?
                AND state = 0
            """, List.of(workMasterId));

        if (rows.isEmpty()) {
            throw new BusinessException("作業マスターが変更されています。");
        }
    }
}