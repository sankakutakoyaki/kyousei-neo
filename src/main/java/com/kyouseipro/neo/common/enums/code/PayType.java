
package com.kyouseipro.neo.common.enums.code;

import com.kyouseipro.neo.interfaces.enums.BaseEnum;

/** アルバイト給与の計算区分 */
public enum PayType implements BaseEnum {
    DAILY(1, "日給"),
    HOURLY(2, "時給");

    private final int code;
    private final String label;

    PayType(int code, String label) {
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
