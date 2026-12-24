"use strict";

import { apiFetch } from "../../core/api/apiFetch.js";
import { getToday } from "../../util/time.js";

export class OrderCashCollectionPanel {
    constructor(root, dialog) {
        this.root = root;
        this.dialog = dialog;
        this.status = root.querySelector("[data-cash-status]");
        this.summary = root.querySelector("[data-cash-summary]");
        this.actual = root.querySelector("[data-cash-actual]");
        this.openButton = root.querySelector("[data-cash-open]");
        this.reloadButton = root.querySelector("[data-cash-reload]");
        this.date = dialog.querySelector("[data-cash-date]");
        this.amount = dialog.querySelector("[data-cash-amount]");
        this.reason = dialog.querySelector("[data-cash-reason]");
        this.reasonField = dialog.querySelector("[data-cash-reason-field]");
        this.difference = dialog.querySelector("[data-cash-difference]");
        this.message = dialog.querySelector("[data-cash-message]");
        this.submit = dialog.querySelector("[data-cash-submit]");
        this.cancel = dialog.querySelector("[data-cash-cancel]");
        this.fill = dialog.querySelector("[data-cash-fill]");
        this.generation = 0;
        this.saving = false;
        this.data = null;
        this.url = null;
        this.bind();
    }

    // 集金画面の操作を設定する
    bind() {
        this.openButton.addEventListener("click", () => this.openDialog());
        this.reloadButton?.addEventListener("click", () => this.refresh());
        this.amount.addEventListener("input", () => this.updateFields());
        this.fill.addEventListener("click", () => {
            if (this.saving || !this.data) return;
            this.amount.value = String(this.data.expectedAmount);
            this.updateFields();
        });
        this.cancel.addEventListener("click", () => {
            if (!this.saving) this.dialog.close();
        });
        this.dialog.addEventListener("cancel", event => {
            if (this.saving) event.preventDefault();
        });
        this.dialog.querySelector("form").addEventListener("submit", event => {
            event.preventDefault();
            void this.save();
        });
    }

    // 担当伝票を開いたときに集金情報を取得する
    async open(orderId, assignmentId) {
        this.close();
        this.url = `/api/my-orders/${orderId}/assignments/${assignmentId}/cash`;
        await this.refresh();
    }

    close() {
        this.generation++;
        this.url = null;
        this.data = null;
        this.summary.hidden = true;
        this.actual.hidden = true;
        this.openButton.hidden = true;
        if (this.reloadButton) this.reloadButton.hidden = true;
        this.status.textContent = "読み込み中...";
        if (this.dialog.open) this.dialog.close();
    }

    // 他の班の登録状況も含めて最新情報を取得する
    async refresh() {
        if (!this.url) return false;
        const generation = ++this.generation;
        const url = this.url;
        this.openButton.hidden = true;
        this.status.textContent = "読み込み中...";
        if (this.reloadButton) this.reloadButton.disabled = true;

        try {
            const response = await apiFetch(url, {method: "GET"});
            if (!this.isCurrent(generation)) return false;
            this.data = response.data;
            this.render();
            return true;
        } catch (error) {
            if (!this.isCurrent(generation)) return false;
            this.data = null;
            this.summary.hidden = true;
            this.actual.hidden = true;
            this.status.textContent = error.message || "集金情報を取得できませんでした。";
            return false;
        } finally {
            if (this.isCurrent(generation) && this.reloadButton) {
                this.reloadButton.hidden = false;
                this.reloadButton.disabled = false;
            }
        }
    }

    isCurrent(generation) {
        return generation === this.generation && this.root.isConnected;
    }

    // 金額を円表示する
    format(value) {
        return Number.isSafeInteger(value)
            ? `${(value === 0 ? 0 : value).toLocaleString("ja-JP")} 円`
            : "—";
    }

    setValue(key, value) {
        const el = this.root.querySelector(`[data-cash-value="${key}"]`);
        if (el) el.textContent = value ?? "—";
    }

    // 集金予定額と集金実績を表示する
    render() {
        const data = this.data;
        const expected = data.expectedAmount;
        const valid = Number.isSafeInteger(expected) && expected >= 0;
        const registered = data.cashCollectionId != null
            && data.collectionState === 0;

        this.summary.hidden = !valid;
        this.actual.hidden = !registered;
        this.openButton.hidden = !valid || data.canRegister !== true || registered;

        for (const key of ["itemAmount", "workAmount", "recycleAmount", "expectedAmount"]) {
            this.setValue(key, this.format(data[key]));
        }
        this.setValue("discountAmount", this.format(-data.discountAmount));

        if (registered) {
            const sameSnapshot = data.snapshotVersion === data.collectionSnapshotVersion;
            this.status.textContent = !sameSnapshot
                ? "集金登録済み（伝票の変更があります。事務所で確認してください。）"
                : data.collectedAmount === expected ? "集金済み" : "集金差額あり";

            this.setValue("collectorName", data.collectorName);
            this.setValue("collectedDate", data.collectedDate);
            this.setValue("collectedAmount", this.format(data.collectedAmount));
            this.setValue("differenceAmount", sameSnapshot && valid
                && Number.isSafeInteger(data.collectedAmount)
                ? this.format(data.collectedAmount - expected) : "—");
            this.setValue("differenceReason", data.differenceReason || "");
        } else if (data.cashCollectionId != null) {
            this.status.textContent = "集金記録を事務所で確認してください。";
        } else if (!valid) {
            this.status.textContent = "集金予定額を確認できません。";
        } else if (data.snapshotVersion == null) {
            this.status.textContent = "作業完了報告前（予定額）";
        } else if (expected === 0) {
            this.status.textContent = "集金不要";
        } else {
            this.status.textContent = "未集金";
        }
    }

    // 最新の集金状況を確認してから登録画面を開く
    async openDialog() {
        if (this.saving || this.opening || this.dialog.open) return;
        this.opening = true;
        try {
            if (!await this.refresh() || this.data?.canRegister !== true
                    || !Number.isSafeInteger(this.data.expectedAmount)
                    || this.data.expectedAmount <= 0) return;

            this.dialog.querySelector("[data-cash-expected]").textContent =
                this.format(this.data.expectedAmount);
            this.dialog.querySelector("[data-cash-employee]").textContent =
                this.data.currentEmployeeName || "—";

            this.date.min = this.data.lastWorkDate;
            this.date.max = getToday();
            this.date.value = getToday();
            this.amount.value = String(this.data.expectedAmount);
            this.reason.value = "";
            this.message.textContent = "";
            this.signature = null;
            this.updateFields();
            this.dialog.showModal();
            this.amount.focus();
        } finally {
            this.opening = false;
        }
    }

    // 金額差と差額理由の入力状態を更新する
    updateFields() {
        if (!this.data) return;
        const amount = Number(this.amount.value);
        const valid = this.amount.value.trim() !== ""
            && Number.isSafeInteger(amount) && amount > 0;
        const difference = valid ? amount - this.data.expectedAmount : null;

        this.difference.textContent = this.format(difference);
        this.reasonField.hidden = !valid || difference === 0;
        this.reason.required = valid && difference !== 0;
        this.submit.disabled = this.saving || !valid;
    }

    // 集金報告を保存する
    async save() {
        if (this.saving || !this.dialog.open || !this.data) return;
        if (!this.dialog.querySelector("form").reportValidity()) return;

        const amount = Number(this.amount.value);
        if (!Number.isSafeInteger(amount) || amount <= 0) return;

        const payload = {
            snapshotVersion: this.data.snapshotVersion,
            collectedAmount: amount,
            collectedDate: this.date.value,
            differenceReason: this.reason.required ? this.reason.value.trim() : ""
        };

        if (this.reason.required && !payload.differenceReason) {
            this.message.textContent = "差額理由を入力してください。";
            return;
        }

        // 同じ内容を再送する場合は同じ要求IDを使用する
        const signature = JSON.stringify(payload);
        if (signature !== this.signature) {
            this.signature = signature;
            this.requestId = crypto.randomUUID();
        }

        const generation = this.generation;
        const url = this.url;
        const controls = [
            this.date, this.amount, this.reason, this.fill,
            this.submit, this.cancel
        ];
        let saved = false;
        this.saving = true;
        controls.forEach(el => el.disabled = true);
        this.message.textContent = "集金実績を登録しています…";

        try {
            await apiFetch(url, {
                data: {...payload, requestId: this.requestId}
            });
            saved = true;
            if (this.isCurrent(generation) && this.dialog.open) {
                this.dialog.close();
            }
        } catch (error) {
            if (this.isCurrent(generation)) {
                this.message.textContent = error.message || "集金登録に失敗しました。";
            }
        } finally {
            this.saving = false;
            controls.forEach(el => el.disabled = false);
            this.updateFields();
        }

        if (saved && this.isCurrent(generation)) {
            await this.refresh();
        }
    }
}