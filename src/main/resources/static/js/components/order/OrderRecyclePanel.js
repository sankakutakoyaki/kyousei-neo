"use strict";

import { DataResolver } from "../../core/behavior/DataResolver.js";
import { DialogService } from "../../core/ui/dialog/DialogService.js";
import { api } from "../../core/api/apiService.js";

export class OrderRecyclePanel {

    constructor(root, onChanged) {
        this.root = root;
        this.onChanged = onChanged;
        this.items = [];
        this.originalItems = [];
        this.ready = false;
        this.readOnly = true;
        this.request = 0;

        const el = selector => root.querySelector(selector);

        this.number = el("#order-recycle-number");
        this.itemCode = el("#order-recycle-item-code");
        this.itemName = el("#order-recycle-item-name");
        this.makerCode = el("#order-recycle-maker-code");
        this.makerName = el("#order-recycle-maker-name");
        this.makerId = el("[data-recycle-maker-id]");
        this.fee = el("[data-recycle-fee]");
        this.paymentType = el("[data-recycle-payment-type]");
        this.useDate = el("[data-recycle-use-date]");
        this.addButton = el("[data-recycle-add]");
        this.tableBody = el("[data-recycle-rows]");
        this.status = el("[data-recycle-status]");

        DataResolver.init(root);

        // コード変更時に以前の料金・名称を無効にする
        this.itemCode.addEventListener("input", () => {
            this.itemName.value = "";
            this.clearPrice();
        });

        this.makerCode.addEventListener("input", () => {
            this.makerId.value = "";
            this.makerName.value = "";
            this.clearPrice();
        });

        // 共通のコード解決完了後に料金を取得する
        for (const input of [this.itemCode, this.makerCode]) {
            input.addEventListener("blur", async () => {
                const group = input.closest("[data-resolve]");

                await DataResolver.resolve(
                    group, group.dataset.resolve
                );

                await this.refreshPrice();
            });
        }

        this.itemName.addEventListener("change", () => {
            queueMicrotask(() => this.refreshPrice());
        });

        this.addButton.addEventListener("click", () => this.add());
    }

    // 受注を開いたときの初期化
    init(data, readOnly = false) {
        this.ready = false;
        let rows = [];

        if (data?.orderId) {
            const json = data.recyclesJson;

            if (json == null) {
                throw new Error("リサイクル明細を取得できませんでした。");
            }

            rows = typeof json === "string" ? JSON.parse(json) : json;

            if (!Array.isArray(rows)) {
                throw new Error("リサイクル明細の形式が不正です。");
            }
        }

        this.items = structuredClone(rows);
        this.originalItems = structuredClone(rows);
        this.readOnly = readOnly;

        this.root.querySelector("[data-recycle-editor]").hidden = readOnly;

        this.clearEditor();
        this.ready = true;
        this.render();
    }

    // メーカー・品目の確定状態を確認する
    getPair() {
        const option = this.itemName.selectedOptions[0];
        const itemId = Number(option?.dataset.parent);
        const makerId = Number(this.makerId.value);

        if (this.itemCode.value.trim() !== this.itemName.value
            || this.makerCode.value.trim() !== this.makerCode.dataset.lastId
            || !Number.isInteger(itemId) || itemId <= 0
            || !Number.isInteger(makerId) || makerId <= 0) {
            return null;
        }

        return {
            makerId,
            itemId,
            makerName: this.makerName.value,
            itemName: option.textContent
        };
    }

    // 料金取得中・コード変更時は登録不可とする
    clearPrice() {
        this.request++;
        this.quote = null;
        this.fee.value = "";
        this.status.textContent = "";
        this.addButton.disabled = true;
    }

    // 税込料金を取得する
    async refreshPrice() {
        if (!this.ready || this.readOnly) return;

        const pair = this.getPair();

        if (!pair) {
            this.clearPrice();
            return;
        }

        const key = `${pair.makerId}:${pair.itemId}`;

        if (this.quote?.key === key) return;

        this.clearPrice();
        const request = this.request;

        const params = new URLSearchParams({
            makerId: pair.makerId,
            itemId: pair.itemId
        });

        this.status.textContent = "料金を取得しています…";

        try {
            const res = await api.get(`/api/recycle/price?${params}`);

            // 別のコードを入力した場合は古い結果を反映しない
            if (request !== this.request || !this.ready) return;

            const amount = Number(res?.data?.taxIncludedPrice);

            if (!Number.isInteger(amount) || amount <= 0
                || amount > 2147483647) {
                throw new Error("税込料金が登録されていません。");
            }

            this.quote = { key, amount };
            this.fee.value = amount.toLocaleString("ja-JP");
            this.status.textContent = "";
            this.addButton.disabled = false;

        } catch (error) {
            if (request !== this.request) return;

            this.status.textContent =
                error.message || "料金を取得できませんでした。";
        }
    }

    // リサイクル明細を追加する
    add() {
        if (!this.ready || this.readOnly) return;

        const number = this.number.value
            .replace(/[-\s]/g, "");

        if (!/^[0-9]{13}$/.test(number)) {
            DialogService.error("管理票番号を13桁で入力してください。");
            this.number.focus();
            return;
        }

        if (this.items.some(item => item.recycleNumber === number)) {
            DialogService.error("既に登録されている管理票番号です。");
            return;
        }

        const pair = this.getPair();

        if (!pair || this.quote?.key !== `${pair.makerId}:${pair.itemId}`) {
            DialogService.error("メーカー・品目・料金を確認してください。");
            return;
        }

        if (this.items.length >= 100) {
            DialogService.error("リサイクル券は100件以内で登録してください。");
            return;
        }

        this.items.push({
            recycleNumber: number,
            ...pair,
            recyclingFee: this.quote.amount,
            paymentType: this.paymentType.value,
            useDate: null
        });

        this.clearEditor();
        this.render();
        this.number.focus();
        this.onChanged?.();
    }

    // 使用・引渡・発送・ロス処理済みの券は編集不可
    isLocked(item) {
        return this.readOnly
            || !!item.useDate
            || !!item.deliveryDate
            || !!item.shippingDate
            || !!item.lossDate;
    }

    remove(index) {
        if (!this.ready || this.isLocked(this.items[index])) return;

        this.items.splice(index, 1);
        this.render();
        this.onChanged?.();
    }

    getItems() {
        return structuredClone(this.items);
    }

    hasChanges() {
        return this.ready
            && JSON.stringify(this.items)
                !== JSON.stringify(this.originalItems);
    }

    reset() {
        this.items = structuredClone(this.originalItems);
        this.clearEditor();
        this.render();
        this.onChanged?.();
    }

    close() {
        this.ready = false;
        this.clearPrice();
    }

    clearEditor() {
        this.number.value = "";
        this.itemCode.value = "";
        this.itemName.value = "";
        this.makerCode.value = "";
        this.makerName.value = "";
        this.makerId.value = "";
        this.paymentType.value = "CASH";

        DataResolver.reset(this.root);
        this.clearPrice();
    }

    // 一覧表示
    render() {
        if (!this.ready) return;

        this.tableBody.replaceChildren();

        this.items.forEach((item, index) => {
            const tr = document.createElement("tr");
            const locked = this.isLocked(item);

            const number = document.createElement("td");
            number.textContent = item.recycleNumber;

            // 品目名とメーカー名を上下2段で表示する
            const name = document.createElement("td");

            const itemLabel = document.createElement("div");
            itemLabel.textContent = item.itemName;

            const makerLabel = document.createElement("div");
            makerLabel.className = "order-recycle-maker-label";
            makerLabel.textContent = item.makerName;

            name.append(itemLabel, makerLabel);

            const fee = document.createElement("td");
            fee.className = "text-right";
            fee.textContent = Number(item.recyclingFee).toLocaleString("ja-JP");

            const payment = document.createElement("td");
            const day = document.createElement("td");
            const action = document.createElement("td");

            const paymentLabel = item.paymentType === "CASH"
                ? "現地集金" : "支払済み";

            day.textContent = item.useDate || "未使用";

            // 未使用・編集可能な明細のみ支払区分を変更できる
            if (locked || item.useDate) {
                payment.textContent = paymentLabel;
            } else {
                const button = document.createElement("button");
                button.type = "button";
                button.className = "order-recycle-payment-btn";
                button.textContent = paymentLabel;
                button.title = "支払区分を変更";
                button.setAttribute("aria-label", `支払区分を変更：${paymentLabel}`);

                button.addEventListener("click", async () => {
                    if (!this.ready || this.isLocked(item) || item.useDate) return;

                    const current = item.paymentType;
                    const next = current === "CASH" ? "PREPAID" : "CASH";
                    const nextLabel = next === "CASH" ? "現地集金" : "支払済み";

                    button.disabled = true;

                    try {
                        const confirmed = await DialogService.confirm(
                            `支払区分を「${paymentLabel}」から「${nextLabel}」に変更しますか？`
                        );

                        if (!confirmed || !this.ready || !this.items.includes(item)
                            || this.isLocked(item) || item.useDate
                            || item.paymentType !== current) return;

                        item.paymentType = next;

                        this.render();
                        this.onChanged?.();
                    } finally {
                        button.disabled = false;
                    }
                });

                payment.append(button);
            }

            // 削除ボタン
            if (!locked) {
                const button = document.createElement("button");
                button.type = "button";
                button.classList.add("img-btn", "order-recycle-dust");
                button.title = "削除";
                button.setAttribute("aria-label", "リサイクル券を削除");

                const img = document.createElement("img");
                img.src = "/icons/dust.png";
                img.alt = "";

                button.append(img);
                button.addEventListener("click", () => this.remove(index));

                action.append(button);
            }

            tr.append(number, name, fee, payment, day, action);
            this.tableBody.append(tr);
        });
    }
}