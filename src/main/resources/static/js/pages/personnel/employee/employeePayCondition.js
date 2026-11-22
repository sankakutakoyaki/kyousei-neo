"use strict";

import { EmployeeRepository } from "../../../repositories/personnel/employee/EmployeeRepository.js";
import { DialogService } from "../../../core/ui/dialog/DialogService.js";

// 現在編集中の給与条件
let selectedPayCondition = null;

// 金額のカンマを除去し、整数の文字列にする
function normalizePayAmount(value) {
    return String(value ?? "").replace(/,/g, "").trim();
}

// DBから取得した金額を3桁区切りで表示
function formatPayAmount(value) {
    if (value == null || value === "") return "";
    return Number(value).toLocaleString("ja-JP", {
        maximumFractionDigits: 0
    });
}

// アルバイトの給与条件履歴を表示
export async function loadEmployeePayConditions(employeeId) {
    const area = document.getElementById("pay-condition-history");
    if (!area) return;

    // フォームを開くたびに編集対象を初期化
    area.replaceChildren();
    selectedPayCondition = null;
    if (!employeeId) return;

    const result = await EmployeeRepository.findPayConditions({
        employeeId,
        state: APP.cache.common.state.INITIAL
    });

    const conditions = result.data ?? [];
    // 最新の給与条件を入力欄に反映する
    const latest = conditions[0];
    // 最新の給与条件を編集対象として保持
    selectedPayCondition = latest ?? null;
    if (latest) {
        const form = document.getElementById("form-02");
        const values = {
            "effective-from": latest.effectiveFrom?.substring(0, 10) ?? "",
            "pay-type": latest.payType,
            "base-rate": latest.baseRate,
            "weekend-addition": latest.weekendAddition,
            "transportation-amount": latest.transportationAmount,
            "payment-method": latest.paymentMethod
        };

        // 給与金額は初期表示時も3桁区切りにする
        Object.entries(values).forEach(([name, value]) => {
            const input = form?.querySelector(`[name="${name}"]`);
            if (!input) return;

            const amountFields = ["base-rate", "weekend-addition", "transportation-amount"];
            input.value = amountFields.includes(name) ? formatPayAmount(value) : (value ?? "");
        });
    }

    // 既存の給与条件は適用開始日を変更できない
    const effectiveFrom = document.querySelector('#form-02 [name="effective-from"]');
    if(effectiveFrom) effectiveFrom.readOnly = !!latest;

    if (conditions.length === 0) {
        area.textContent = "給与条件は未登録です。";
        const button = document.getElementById("pay-condition-save");
        if (button) button.disabled = false;
        return;
    }

    // 給与条件の履歴を3列の一覧として表示
    const list = document.createElement("div");
    list.className = "pay-condition-history-list";

    // 履歴に給与条件の全項目を表示
    const header = document.createElement("div");
    header.className = "pay-condition-history-header";
    ["適用開始日", "区分", "支払方法", "基本単価", "土日加算", "交通費"].forEach(text => {
        const cell = document.createElement("span");
        cell.textContent = text;
        header.append(cell);
    });
    list.append(header);

    // 履歴を選択すると該当する給与条件を表示
    conditions.forEach(condition => {
        const row = document.createElement("button");
        row.type = "button";
        row.className = "pay-condition-history-item";
        // 初期表示中の給与条件を選択状態にする
        if (condition === selectedPayCondition) {
            row.classList.add("is-selected");
        }
        // 金額を3桁区切りにし、支払方法も表示
        const type = Number(condition.payType) === 1 ? "日給" : "時給";
        const method = Number(condition.paymentMethod) === 1 ? "現金" : "振込";
        const date = condition.effectiveFrom?.substring(0, 10).replace(/-/g, "/") ?? "";

        [
            date,
            type,
            method,
            formatPayAmount(condition.baseRate),
            formatPayAmount(condition.weekendAddition),
            formatPayAmount(condition.transportationAmount)
        ].forEach(text => {
            const cell = document.createElement("span");
            cell.textContent = text;
            row.append(cell);
        });

        row.addEventListener("click", () => {
            // 選択した履歴を編集対象にする
            selectedPayCondition = condition;
            // 選択中の履歴だけ背景色を付ける
            list.querySelectorAll(".pay-condition-history-item").forEach(item => {
                item.classList.toggle("is-selected", item === row);
            });
            const form = document.getElementById("form-02");
            if (!form) return;

            const values = {
                "effective-from": condition.effectiveFrom?.substring(0, 10) ?? "",
                "pay-type": condition.payType,
                "base-rate": condition.baseRate,
                "weekend-addition": condition.weekendAddition,
                "transportation-amount": condition.transportationAmount,
                "payment-method": condition.paymentMethod
            };

            // 給与金額は初期表示時も3桁区切りにする
            Object.entries(values).forEach(([name, value]) => {
                const input = form?.querySelector(`[name="${name}"]`);
                if (!input) return;

                const amountFields = ["base-rate", "weekend-addition", "transportation-amount"];
                input.value = amountFields.includes(name) ? formatPayAmount(value) : (value ?? "");
            });

            // 既存条件の適用開始日は変更不可
            const effectiveFrom = document.querySelector('#form-02 [name="effective-from"]');
            if(effectiveFrom) effectiveFrom.readOnly = !!selectedPayCondition;

            // 履歴を選択した直後は未変更
            const button = document.getElementById("pay-condition-save");
            if (button) button.disabled = true;
        });

        list.append(row);
    });
    area.append(list);
}

// 給与条件の新規登録・更新
export async function saveEmployeePayCondition(employeeId) {
    const form = document.getElementById("form-02");
    if (!form || !employeeId) return;

    const value = name => form.querySelector(`[name="${name}"]`)?.value ?? "";
    const values = {
        payType: Number(value("pay-type")),
        baseRate: normalizePayAmount(value("base-rate")),
        weekendAddition: normalizePayAmount(value("weekend-addition")),
        transportationAmount: normalizePayAmount(value("transportation-amount")),
        paymentMethod: Number(value("payment-method"))
    };

    // 金額は0以上、小数2桁まで
    const amounts = [values.baseRate, values.weekendAddition, values.transportationAmount];
    const valid = amounts.every(v =>
        /^\d+$/.test(v) && Number(v) <= 9999999999
    );
    if (!valid) {
        DialogService.error("金額は0以上、小数2桁以内で入力してください。");
        return;
    }

    const editing = !!selectedPayCondition;
    const params = editing
        ? {
            employeePayConditionId: selectedPayCondition.employeePayConditionId,
            version: selectedPayCondition.version,
            ...values
        }
        : {
            employeeId,
            effectiveFrom: value("effective-from"),
            ...values
        };

    if (!editing && !params.effectiveFrom) {
        DialogService.error("適用開始日を入力してください。");
        return;
    }
    if (editing && (params.employeePayConditionId == null || params.version == null)) {
        DialogService.error("更新対象の給与条件を確認できません。");
        return;
    }

    const button = document.getElementById("pay-condition-save");
    if (button) button.disabled = true;

    try {
        // 更新では社員IDと適用開始日を送信しない
        const result = await EmployeeRepository.savePayCondition(params);
        if (!result.ok) {
            throw new Error(result.message || "給与条件を保存できませんでした。");
        }
        await loadEmployeePayConditions(employeeId);
        DialogService.info("給与条件を保存しました。");
    } catch (error) {
        console.error("給与条件保存エラー", error);
        DialogService.error(error.message || "給与条件を保存できませんでした。");
    } finally {
        if (button) button.disabled = true;
    }
}

// 給与条件の保存ボタンと変更検知を初期化
export function initEmployeePayCondition(employeeId) {
    const button = document.getElementById("pay-condition-save");
    const form = document.getElementById("form-02");
    if (!button || !form) return;

    button.disabled = true;
    button.onclick = () => saveEmployeePayCondition(employeeId);

    // 新しい給与条件は現在の金額を引き継ぎ、適用開始日だけ再入力
    const newButton = form.querySelector("#pay-condition-new");
    if(newButton){
        // 新しい給与条件を追加
        newButton.onclick = () => {
            selectedPayCondition = null;
            // 新規登録時は履歴の選択状態を解除
            document.querySelectorAll("#form-02 .pay-condition-history-item").forEach(item => {
                item.classList.remove("is-selected");
            });
            const date = form.querySelector('[name="effective-from"]');
            if(date){
                date.readOnly = false;
                date.value = "";
                date.focus();
            }

            // 日付が未入力なので保存不可
            button.disabled = !hasPayConditionChanges();
        };
    }

    // イベントの重複登録を防止
    const panel = form.querySelector("#parttime-pay-tab");
    if (!panel || panel.dataset.payChangeInitialized === "true") return;
    panel.dataset.payChangeInitialized = "true";

    const update = () => {
        button.disabled = !hasPayConditionChanges();
    };
    panel.addEventListener("input", update);
    panel.addEventListener("change", update);
}

// 編集対象と現在の入力値を比較
function hasPayConditionChanges() {
    const form = document.getElementById("form-02");
    if (!form) return false;

    // 新規追加時は適用開始日の入力を必須にする
    if (!selectedPayCondition) {
        return !!form.querySelector('[name="effective-from"]')?.value;
    }

    const fields = [
        ["pay-type", "payType"],
        ["base-rate", "baseRate"],
        ["weekend-addition", "weekendAddition"],
        ["transportation-amount", "transportationAmount"],
        ["payment-method", "paymentMethod"]
    ];

    return fields.some(([name, key]) => {
        // カンマ表示を除いてから変更を比較
        const value = form.querySelector(`[name="${name}"]`)?.value;
        const normalized = ["baseRate", "weekendAddition", "transportationAmount"].includes(key)
            ? normalizePayAmount(value)
            : value;
        return normalized === "" || Number(normalized) !== Number(selectedPayCondition[key]);
    });
}