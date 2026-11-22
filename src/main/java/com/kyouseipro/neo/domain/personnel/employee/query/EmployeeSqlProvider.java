package com.kyouseipro.neo.domain.personnel.employee.query;

import java.util.HashMap;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.kyouseipro.neo.common.enums.system.QueryId;
import com.kyouseipro.neo.common.enums.system.QueryKind;
import com.kyouseipro.neo.common.enums.system.QueryType;
import com.kyouseipro.neo.interfaces.sql.SqlProviderPart;
import com.kyouseipro.neo.sql.model.QueryDefinition;
import com.kyouseipro.neo.sql.provider.Tables;
import com.kyouseipro.neo.sql.query.personnel.employee.EmployeeQuery;

@Component
public class EmployeeSqlProvider implements SqlProviderPart {

    @Override
    public Map<QueryId, QueryDefinition> provide() {
        Map<QueryId, QueryDefinition> map = new HashMap<>();

        map.put(QueryId.EMPLOYEE_DETAIL, EmployeeQuery.employeeDetail());
        map.put(QueryId.EMPLOYEE_LIST, EmployeeQuery.employeeList());
        map.put(QueryId.EMPLOYEE_CSV, EmployeeQuery.employeeCsv());
        map.put(QueryId.EMPLOYEE_DELETE_BY_IDS, new QueryDefinition(QueryType.UPDATE, QueryKind.DELETE_BY_IDS, Tables.EMPLOYEE_BY_IDS));
        map.put(QueryId.EMPLOYEE_SAVE, new QueryDefinition(QueryType.UPDATE, QueryKind.EMPLOYEE_SAVE, Tables.EMPLOYEE_BY_IDS));
        map.put(QueryId.EMPLOYEE_RESOLVE, EmployeeQuery.employeeResolve());
        map.put(QueryId.EMPLOYEE_WORK_CATEGORY_LIST, EmployeeQuery.employeeWorkCategoryList());
        map.put(QueryId.EMPLOYEE_WORK_CATEGORY_MEMBER_LIST, EmployeeQuery.employeeWorkCategoryMemberList());
        // アルバイト給与条件の履歴取得
        map.put(QueryId.EMPLOYEE_PAY_CONDITION_DETAIL, EmployeeQuery.employeePayConditionDetail());
        // アルバイト給与条件は専用Handlerで入力検証して保存
        map.put(QueryId.EMPLOYEE_PAY_CONDITION_SAVE, new QueryDefinition(QueryType.UPDATE, QueryKind.EMPLOYEE_PAY_CONDITION_SAVE, Tables.EMPLOYEE_PAY_CONDITION_BY_IDS));        // ===== 参照権限 =====
        map.get(QueryId.EMPLOYEE_DETAIL).setPermissionTable("employees");
        map.get(QueryId.EMPLOYEE_LIST).setPermissionTable("employees");
        map.get(QueryId.EMPLOYEE_CSV).setPermissionTable("employees");
        map.get(QueryId.EMPLOYEE_RESOLVE).setPermissionTable("employees");
        map.get(QueryId.EMPLOYEE_WORK_CATEGORY_LIST).setPermissionTable("employees");
        map.get(QueryId.EMPLOYEE_WORK_CATEGORY_MEMBER_LIST).setPermissionTable("employees");
        // ===== 業務操作権限 =====
        map.get(QueryId.EMPLOYEE_SAVE).setPermissionOperation("employee.save");
        // 給与条件の保存は管理者・マスター権限に限定
        map.get(QueryId.EMPLOYEE_PAY_CONDITION_SAVE).setPermissionOperation("employee.pay.save");
        // 給与条件の参照は管理者・マスター権限に限定
        map.get(QueryId.EMPLOYEE_PAY_CONDITION_DETAIL).setPermissionOperation("employee.pay.read");

        return map;
    }
}