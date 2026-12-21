package com.kyouseipro.neo.domain.business.recycle.repository;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Repository;

import com.kyouseipro.neo.common.combo.entity.ComboDto;
import com.kyouseipro.neo.common.enums.code.State;
import com.kyouseipro.neo.common.exception.BusinessException;
import com.kyouseipro.neo.domain.business.recycle.query.RecycleSqlBuilder;
import com.kyouseipro.neo.interfaces.sql.LogSqlProvider;
import com.kyouseipro.neo.sql.model.SqlResult;
import com.kyouseipro.neo.sql.model.TableMeta;
import com.kyouseipro.neo.sql.provider.LogSqlProviderResolver;
import com.kyouseipro.neo.sql.repository.SqlRepository;

import lombok.RequiredArgsConstructor;

@Repository
@RequiredArgsConstructor
public class RecycleRepository {
    private final SqlRepository sqlRepository;
    private final LogSqlProviderResolver resolver;

    public List<ComboDto> findItemCombo() {
        String sql = """
            SELECT *
            FROM recycle_items
            WHERE state = ? ORDER BY code
        """;

        return sqlRepository.queryList(
            sql,
            (ps, p) -> {
                ps.setInt(1, State.INITIAL.getCode());
            },
            rs -> {
                ComboDto c = new ComboDto(
                    rs.getLong("code"),
                    rs.getString("name"),
                    rs.getLong("recycle_item_id"));
                return c;
            }
        );
    }

    public List<ComboDto> findMakerCombo() {
        String sql = """
            SELECT *
            FROM recycle_makers
            WHERE state = ? ORDER BY code
        """;

        return sqlRepository.queryList(
            sql,
            (ps, p) -> {
                ps.setInt(1, State.INITIAL.getCode());
            },
            rs -> {
                ComboDto c = new ComboDto(
                    rs.getLong("code"),
                    rs.getString("name"),
                    rs.getLong("recycle_maker_id"));
                return c;
            }
        );
    }

    public int updateRecycleDelivery(TableMeta meta, Map<String,Object> req, String editor){
        req.put("editor", editor);

        String recycleNumber = String.valueOf(req.get("recycleNumber"));
        Map<String,Object> recycle = findRecycleByNumber(recycleNumber);
        if(recycle == null){
            throw new BusinessException("使用登録されていないため引渡登録できません");
        }
        if(recycle.get("shippingDate") != null){
            throw new BusinessException("既に発送登録済です");
        }

        LogSqlProvider logProvider = resolver.resolve(meta.tableName());
        SqlResult result = RecycleSqlBuilder.buildRecycleDeliverySave(
            meta,
            req,
            logProvider
        );
        return sqlRepository.updateRequired(
            result.getSql(),
            result.getParams(),
            "引渡登録に失敗しました"
        );
    }

    public int updateRecycleShipping(TableMeta meta, Map<String,Object> req, String editor){
        req.put("editor", editor);

        String recycleNumber = String.valueOf(req.get("recycleNumber"));
        Map<String,Object> recycle = findRecycleByNumber(recycleNumber);
        if(recycle == null){
            throw new BusinessException("使用登録されていないため発送登録できません");
        }
        if(recycle.get("deliveryDate") == null){
            throw new BusinessException("引渡されていないため発送登録できません");
        }
        if(recycle.get("shippingDate") != null){
            throw new BusinessException("既に発送登録済です");
        }

        LogSqlProvider logProvider = resolver.resolve(meta.tableName());
        SqlResult result = RecycleSqlBuilder.buildRecycleShippingSave(
            meta,
            req,
            logProvider
        );
        return sqlRepository.updateRequired(
            result.getSql(),
            result.getParams(),
            "発送登録に失敗しました"
        );
    }

    public int updateRecycleLoss(TableMeta meta, Map<String,Object> req, String editor){
        req.put("editor", editor);
        String recycleNumber = String.valueOf(req.get("recycleNumber"));
        Map<String,Object> recycle = findRecycleByNumber(recycleNumber);

        if (recycle == null) {
            return insertLoss(meta, req, editor);
        }
        if (recycle.get("orderId") != null) {
            throw new BusinessException(
                "受注に紐付くリサイクル券です。受注側で確認してください。"
            );
        }
        return updateLoss(meta, req, editor);
    }

    private Map<String,Object> findRecycleByNumber(String recycleNumber){
        String sql = """
            SELECT
                recycle_id,
                recycle_number,
                order_id,
                use_date,
                delivery_date,
                shipping_date,
                loss_date,
                state
            FROM recycles
            WHERE recycle_number = ?
            AND state = ?
        """;
        List<Map<String,Object>> list = 
            sqlRepository.selectMap(sql, List.of(recycleNumber, State.INITIAL.getCode()));
        return list.isEmpty()? null: list.get(0);
    }

    private int updateLoss(TableMeta meta, Map<String,Object> req, String editor){
        LogSqlProvider logProvider = resolver.resolve(meta.tableName());
        SqlResult result = RecycleSqlBuilder.buildRecycleLossUpdate(meta, req, logProvider);

        return sqlRepository.updateRequired(
            result.getSql(),
            result.getParams(),
            "ロス登録に失敗しました"
        );
    }

    private int insertLoss(TableMeta meta, Map<String,Object> req, String editor){
        Map<String,Object> insert = new HashMap<>();
        insert.put("recycleNumber", req.get("recycleNumber"));
        insert.put("lossDate", req.get("lossDate"));
        insert.put("remarks", req.get("remarks"));
        insert.put("state", State.INITIAL.getCode());
        insert.put("editor", editor);

        LogSqlProvider logProvider = resolver.resolve(meta.tableName());
        SqlResult result = RecycleSqlBuilder.buildRecycleLossInsert(meta, insert, logProvider);

        return sqlRepository.updateRequired(
            result.getSql(),
            result.getParams(),
            "ロス登録に失敗しました"
        );
    }

    // 保存対象の料金をロックして取得する
    public Map<String, Object> findPriceForUpdate(int makerId, int itemId) {
        var rows = sqlRepository.selectMap(
            """
            SELECT recycle_price_id, version
            FROM dbo.recycle_prices WITH (UPDLOCK, HOLDLOCK)
            WHERE recycle_maker_id = ?
            AND recycle_item_id = ?
            AND state = ?
            """,
            List.of(makerId, itemId, State.INITIAL.getCode())
        );

        if (rows.size() > 1) {
            throw new BusinessException("料金マスターが重複しています。");
        }

        return rows.isEmpty() ? null : rows.get(0);
    }

    // メーカー・品目からリサイクル料金を取得
    public Map<String, Object> findPrice(int makerId, int itemId) {
        List<Map<String, Object>> rows = sqlRepository.selectMap(
            """
            SELECT
                p.recycle_price_id,
                p.price,
                p.tax_included_price
            FROM dbo.recycle_prices p
            INNER JOIN dbo.recycle_makers m
                ON m.recycle_maker_id = p.recycle_maker_id
                AND m.state = 0
            INNER JOIN dbo.recycle_items i
                ON i.recycle_item_id = p.recycle_item_id
                AND i.state = 0
            WHERE p.recycle_maker_id = ?
            AND p.recycle_item_id = ?
            AND p.state = 0
            """,
            List.of(makerId, itemId)
        );

        if (rows.isEmpty()) {
            throw new BusinessException("リサイクル料金が登録されていません。");
        }

        if (rows.size() > 1) {
            throw new BusinessException("リサイクル料金が重複しています。");
        }

        if (rows.get(0).get("taxIncludedPrice") == null) {
            throw new BusinessException("税込料金が登録されていません。");
        }

        return rows.get(0);
    }

    // 受注に紐付くリサイクル券は通常の管理画面から変更させない
    public void requireStandaloneForUpdate(long recycleId) {
        var rows = sqlRepository.selectMap("""
            SELECT recycle_id, order_id
            FROM dbo.recycles WITH (UPDLOCK, HOLDLOCK)
            WHERE recycle_id = ?
                AND state = ?
            """, List.of(recycleId, State.INITIAL.getCode()));

        if (rows.isEmpty()) {
            throw new BusinessException("リサイクル券が見つかりません。");
        }

        if (rows.get(0).get("orderId") != null) {
            throw new BusinessException(
                "受注に紐付くリサイクル券です。受注画面から変更してください。"
            );
        }
    }
}