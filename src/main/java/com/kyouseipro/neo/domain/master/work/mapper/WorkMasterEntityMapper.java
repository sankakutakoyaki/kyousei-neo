package com.kyouseipro.neo.domain.master.work.mapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import com.kyouseipro.neo.domain.master.work.model.WorkMasterEntity;

public class WorkMasterEntityMapper {

    public static WorkMasterEntity map(ResultSet rs) throws SQLException {
        WorkMasterEntity entity = new WorkMasterEntity();

        entity.setWorkMasterId(rs.getLong("work_master_id"));
        entity.setWorkCode(rs.getString("work_code"));
        entity.setWorkName(rs.getString("work_name"));
        entity.setWorkPrice(rs.getBigDecimal("work_price"));

        // 未設定の単価はNULLのまま取得する
        entity.setEvaluationPrice(
            rs.getObject("evaluation_price", Integer.class)
        );
        entity.setPartnerPrice(
            rs.getObject("partner_price", Integer.class)
        );

        entity.setState(rs.getInt("state"));
        entity.setVersion(rs.getInt("version"));

        return entity;
    }
}