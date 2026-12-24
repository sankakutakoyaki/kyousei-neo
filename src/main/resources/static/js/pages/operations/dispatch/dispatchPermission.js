"use strict";

// 配車の追加・移動・解除が可能な受注状態
const editableStatuses = new Set(["ACTIVE", "NEEDS_ACTION", "ABSENT"]);

export function isDispatchEditable(order) {
    return order?.orderState === 0 && editableStatuses.has(order.orderStatus);
}

// 編集不可の伝票が1件でもある班は乗務員変更を禁止する
export function isCrewMembersEditable(crew) {
    return Array.isArray(crew?.assignments)
        && crew.assignments.every(isDispatchEditable);
}