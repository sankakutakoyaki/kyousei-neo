
package com.kyouseipro.neo.sql.handler;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.kyouseipro.neo.common.enums.code.PayType;
import com.kyouseipro.neo.common.enums.code.PaymentMethod;
import com.kyouseipro.neo.common.enums.code.State;
import com.kyouseipro.neo.common.enums.system.QueryKind;
import com.kyouseipro.neo.common.exception.BusinessException;
import com.kyouseipro.neo.interfaces.sql.QueryHandler;
import com.kyouseipro.neo.sql.model.QueryDefinition;
import com.kyouseipro.neo.sql.model.SelectRequest;
import com.kyouseipro.neo.sql.provider.Tables;
import com.kyouseipro.neo.sql.repository.BaseSqlRepository;
import com.kyouseipro.neo.sql.repository.SqlRepository;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class EmployeePayConditionHandler implements QueryHandler {

    private final BaseSqlRepository baseRepository;
    private final SqlRepository sqlRepository;

    private static final Set<String> FIELDS = Set.of(
        "employeePayConditionId", "employeeId", "effectiveFrom",
        "payType", "baseRate", "weekendAddition",
        "transportationAmount", "paymentMethod", "version", "editor"
    );

    @Override
    public boolean supports(QueryKind kind) {
        return kind == QueryKind.EMPLOYEE_PAY_CONDITION_SAVE;
    }

    @Override
    @Transactional
    public Object execute(QueryDefinition def, SelectRequest req) {
        Map<String, Object> params = new HashMap<>(req.getParams());
        String editor = String.valueOf(params.remove("editor"));

        // 保存できる項目を給与条件のカラムに限定
        if (!FIELDS.containsAll(params.keySet())) {
            throw new BusinessException("給与条件に使用できない項目があります。");
        }

        long id = number(params.get("employeePayConditionId"));
        boolean insert = id == 0;

        if (insert) {
            validateInsert(params);
            params.put("state", State.INITIAL.getCode());
            params.remove("version");
            Long savedId = baseRepository.insert(
                Tables.EMPLOYEE_PAY_CONDITION_BY_IDS, params, editor);
            return Map.of("data", savedId, "count", 1);
        }

        validateUpdate(id, params);
        int count = baseRepository.update(
            Tables.EMPLOYEE_PAY_CONDITION_BY_IDS, params, editor);
        return Map.of("data", id, "count", count);
    }

    private void validateInsert(Map<String, Object> params) {
        long employeeId = number(params.get("employeeId"));

        // 有効なアルバイト社員のみ登録可能
        if (employeeId <= 0 || sqlRepository.selectMap(
            """
            SELECT employee_id FROM dbo.employees
            WHERE employee_id = ? AND category = 2 AND state = 0
            """,
            List.of(employeeId)
        ).isEmpty()) {
            throw new BusinessException("有効なアルバイト社員を指定してください。");
        }

        try {
            LocalDate.parse(String.valueOf(params.get("effectiveFrom")));
        } catch (RuntimeException e) {
            throw new BusinessException("適用開始日が正しくありません。");
        }

        validateValues(params, true);
    }

    private void validateUpdate(long id, Map<String, Object> params) {
        if (!params.containsKey("version") || number(params.get("version")) < 0) {
            throw new BusinessException("更新用のversionが正しくありません。");
        }

        // 社員と適用開始日は変更禁止
        if (params.containsKey("employeeId") || params.containsKey("effectiveFrom")) {
            throw new BusinessException("社員と適用開始日は変更できません。");
        }

        var rows = sqlRepository.selectMap(
            """
            SELECT employee_id FROM dbo.employee_pay_conditions
            WHERE employee_pay_condition_id = ? AND state = 0
            """,
            List.of(id)
        );

        if (rows.isEmpty()) {
            throw new BusinessException("給与条件が見つかりません。");
        }

        long employeeId = ((Number) rows.get(0).get("employeeId")).longValue();
        if (sqlRepository.selectMap(
            """
            SELECT employee_id FROM dbo.employees
            WHERE employee_id = ? AND category = 2 AND state = 0
            """,
            List.of(employeeId)
        ).isEmpty()) {
            throw new BusinessException("有効なアルバイト社員ではありません。");
        }

        validateValues(params, false);
    }

    private void validateValues(Map<String, Object> params, boolean insert) {
        if (insert || params.containsKey("payType")) {
            int type = (int) number(params.get("payType"));
            if (type != PayType.DAILY.getCode() && type != PayType.HOURLY.getCode()) {
                throw new BusinessException("給与区分が正しくありません。");
            }
        }

        if (insert || params.containsKey("paymentMethod")) {
            int method = (int) number(params.get("paymentMethod"));
            if (method != PaymentMethod.DAILY_CASH.getCode()
                    && method != PaymentMethod.MONTHLY_TRANSFER.getCode()) {
                throw new BusinessException("支払方法が正しくありません。");
            }
        }

        // 金額は0以上、整数10桁以内（円単位）
        for (String key : List.of(
                "baseRate", "weekendAddition", "transportationAmount")) {
            if (!insert && !params.containsKey(key)) continue;
            try {
                BigDecimal value = new BigDecimal(String.valueOf(params.get(key)));
                if (value.signum() < 0 || value.stripTrailingZeros().scale() > 0
                        || value.compareTo(new BigDecimal("9999999999")) > 0) {
                    throw new NumberFormatException();
                }
            } catch (NumberFormatException e) {
                throw new BusinessException(key + " の金額が正しくありません。");
            }
        }
    }

    private long number(Object value) {
        if (value == null) return 0;
        try {
            return new BigDecimal(value.toString()).longValueExact();
        } catch (RuntimeException e) {
            throw new BusinessException("数値が正しくありません。");
        }
    }
}
