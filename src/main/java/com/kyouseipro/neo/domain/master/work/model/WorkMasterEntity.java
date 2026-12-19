package com.kyouseipro.neo.domain.master.work.model;

import java.math.BigDecimal;
import lombok.Data;

@Data
public class WorkMasterEntity {
    private long workMasterId;
    private String workCode;
    private String workName;
    private BigDecimal workPrice;

    // 社員の給与評価に使用する単価
    private Integer evaluationPrice;

    // 協力会社への統一支払単価
    private Integer partnerPrice;

    private int state;
    private int version;
}