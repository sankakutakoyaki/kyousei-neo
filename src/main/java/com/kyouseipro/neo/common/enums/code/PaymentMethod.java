
package com.kyouseipro.neo.common.enums.code;

import com.kyouseipro.neo.interfaces.enums.BaseEnum;

/** アルバイト給与の支払方法 */
public enum PaymentMethod implements BaseEnum {
    DAILY_CASH(1, "日払い"),
    MONTHLY_TRANSFER(2, "月払い");

    private final int code;
    private final String label;

    PaymentMethod(int code, String label) {
        this.code = code;
        this.label = label;
    }

    @Override
    public int getCode() {
        return code;
    }

    @Override
    public String getLabel() {
        return label;
    }
}
