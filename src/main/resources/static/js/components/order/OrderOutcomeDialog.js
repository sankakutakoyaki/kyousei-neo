"use strict";

import { isSimpleWorkResult } from "./orderEnums.js";
import { apiFetch } from "../../core/api/apiFetch.js";
import { DialogService } from "../../core/ui/dialog/DialogService.js";

export class OrderOutcomeDialog {

    constructor(root, onSaved) {
        this.root = root;
        this.onSaved = onSaved;
        this.el = key => root.querySelector(`[data-outcome-${key}]`);

        this.el("cancel").addEventListener("change", () => this.update());
        this.el("type").addEventListener("change", () => this.update());
        this.el("close").addEventListener("click", () => {
            if (!this.saving) root.close();
        });
        root.addEventListener("cancel", e => {
            if (this.saving) e.preventDefault();
        });
        root.querySelector("form").addEventListener("submit", e => {
            e.preventDefault();
            void this.save();
        });
    }

    // 精算待ちを解除できるか確認する
    static async canReopen(orderId) {
        const response = await apiFetch(`/api/order-outcomes/${orderId}/reopen`, {
            method: "GET"
        });
        return response.data?.allowed === true;
    }

    async open(entity, canApply = () => true) {
        if (this.opening || this.saving) return;
        this.opening = true;

        try {
            const reopen = entity.orderStatus === "AWAITING_SETTLEMENT";
            let order;

            if (reopen) {
                if (!await OrderOutcomeDialog.canReopen(entity.orderId))
                    throw new Error("結果を取り消す権限がありません。");
                order = entity;
            } else {
                const response = await apiFetch(`/api/order-outcomes/${entity.orderId}`, {
                    method: "GET"
                });
                order = response.data;
            }

            if (!this.root.isConnected || !canApply()) return;

            if (order.version !== entity.version)
                throw new Error("受注が更新されています。受注詳細を開き直してください。");

            if (!reopen && ["CANCELLED", "COMPLETED", "AWAITING_SETTLEMENT"].includes(order.orderStatus))
                throw new Error("受注状態が変更されています。開き直してください。");

            this.order = order;
            this.reopen = reopen;
            this.el("summary").textContent = `受注 ${order.orderId}　${order.title || ""}`;
            this.el("title").textContent = reopen ? "作業結果の取消" : "受注の結果報告";
            this.el("description").textContent = reopen
                ? "作業結果を未報告に戻し、伝票を再編集できるようにします。"
                : "結果は同じ伝票・作業日の全班に反映します。搬入不可・日延は訪問日未定・要対応になります。";

            this.el("type").value = "COMPLETED";
            this.el("reason").value = "";
            this.el("cancel").value = "";
            this.el("day").value = order.visitDate || order.lastWorkDate || "";
            this.el("status").textContent = "";
            this.signature = null;

            this.update();
            this.root.showModal();
        } catch (error) {
            if (canApply()) DialogService.error(error.message);
        } finally {
            this.opening = false;
        }
    }

    update() {
        this.el("type-field").hidden = this.reopen;
        this.el("type").required = !this.reopen;

        if (this.reopen) {
            this.el("cancel-field").hidden = true;
            this.el("cancel").required = false;
            this.el("day-field").hidden = true;
            this.el("day").required = false;
            this.el("reason-field").hidden = false;
            this.el("reason").required = true;
            this.el("confirm").hidden = false;
            this.el("confirm").textContent = "作業結果を取り消して、未完了に戻しますか？";
            return;
        }

        const type = this.el("type").value;
        const cancel = type === "CANCELLED";
        const correction = this.order?.outcomeType !== "ABSENT"
            && (!!this.order?.outcomeType || !!this.order?.hasWorkResult);
        const reason = correction || !isSimpleWorkResult(type);

        this.el("cancel-field").hidden = !cancel;
        this.el("cancel").required = cancel;
        this.el("day-field").hidden = cancel;
        this.el("day").required = !cancel;
        this.el("reason-field").hidden = !reason;
        this.el("reason").required = cancel ? this.el("cancel").value === "OTHER" : reason;
        this.el("confirm").hidden = reason;
        this.el("confirm").textContent = type === "ABSENT"
            ? "不在として訪問したことを記録しますか？記録時刻も保存されます。"
            : "作業を完了として報告しますか？";
    }

    async save() {
        if (this.saving) return;

        const reason = this.el("reason").value.trim();
        if (this.reopen && !reason) {
            this.el("status").textContent = "取消理由を入力してください。";
            return;
        }

        const payload = this.reopen ? {
            version: this.order.version,
            reason
        } : {
            version: this.order.version,
            type: this.el("type").value,
            reason: this.el("reason-field").hidden ? "" : reason,
            cancelReason: this.el("type").value === "CANCELLED"
                ? this.el("cancel").value : null,
            workDate: this.el("day").value || null
        };

        const signature = JSON.stringify(payload);
        if (signature !== this.signature) {
            this.signature = signature;
            this.requestId = crypto.randomUUID();
        }

        this.saving = true;
        const controls = this.root.querySelectorAll("button,input,select,textarea");
        controls.forEach(el => el.disabled = true);

        const url = `/api/order-outcomes/${this.order.orderId}`
            + (this.reopen ? "/reopen" : "");

        try {
            await apiFetch(url, { data: { ...payload, requestId: this.requestId } });
            this.root.close();
            await this.onSaved();
        } catch (error) {
            this.el("status").textContent = error.message;
        } finally {
            this.saving = false;
            controls.forEach(el => el.disabled = false);
        }
    }
}