"use strict"

export const createItemMasterColumns = () => [
    {
        field: "janCode",
        label: "JANコード",
        sortable: true,
        default: "登録なし"
    },
    {
        field: "itemMaker",
        label: "メーカー",
        sortable: true,
        default: "登録なし"
    },
    {
        field: "itemName",
        label: "商品名",
        sortable: true,
        default: "登録なし"
    },
    {
        field: "itemModel",
        label: "型番",
        sortable:true,
        default: "登録なし"
    }
];

// 金額表示（未設定と0円を区別する）
const formatWorkPrice = value => {
    if (value == null || value === "") return "";
    return Number(value).toLocaleString("ja-JP");
};

export const createWorkMasterColumns = () => [
    {
        field: "workCode",
        label: "コード",
        sortable: true,
        default: "登録なし"
    },
    {
        field: "workName",
        label: "作業名",
        sortable: true,
        default: "登録なし"
    },
    {
        field: "workPrice",
        label: "標準単価",
        sortable: true,
        class: "text-right",
        format: formatWorkPrice
    },
    {
        field: "evaluationPrice",
        label: "評価単価",
        sortable: true,
        class: "text-right",
        format: formatWorkPrice
    },
    {
        field: "partnerPrice",
        label: "支払単価",
        sortable: true,
        class: "text-right",
        format: formatWorkPrice
    }
];